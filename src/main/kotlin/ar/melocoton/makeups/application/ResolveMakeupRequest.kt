package ar.melocoton.makeups.application

import ar.melocoton.auth.application.port.UserAccountRepository
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.requireFreePlace
import ar.melocoton.makeups.application.port.CounterProposalNotice
import ar.melocoton.makeups.application.port.CounterProposalSender
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequest
import ar.melocoton.makeups.domain.MakeupRequestNotFound
import ar.melocoton.makeups.domain.TargetLesson
import ar.melocoton.makeups.domain.horizonEnd
import ar.melocoton.makeups.domain.requireValidTarget
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.application.port.AfterCommit
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotNotFound
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/** The result of approving a request: the request as it is now and the make-up booking it created. */
data class ApprovedMakeup(val request: MakeupRequestView, val booking: Booking)

/**
 * CU-08, the lead teacher's answer to a pending request (RF-16, RF-17): approve, reject or counter-propose.
 *
 * Lock order of an approval: student, then the target slot, then the request (D-43). The request is first read
 * without a lock only to learn which student and slot to lock; the state is checked on the locked row.
 * Counter-proposing takes no place, so it locks the student (the fixed slot must not change while the target is
 * validated, DI-165) and then the request, but no slot. Rejecting locks the request alone.
 */
@Service
class ResolveMakeupRequest(
    private val students: StudentRepository,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val closures: LessonClosureRepository,
    private val requests: MakeupRequestRepository,
    private val queries: MakeupRequestQueries,
    private val accounts: UserAccountRepository,
    private val settings: SettingsRepository,
    private val busyDates: StudentBusyDates,
    private val sender: CounterProposalSender,
    private val afterCommit: AfterCommit,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    fun approve(requestId: Long, actorId: Long): ApprovedMakeup {
        val now = WorkshopTime.now(clock)
        val unlocked = requests.findById(requestId) ?: throw MakeupRequestNotFound()
        val student = students.lockById(unlocked.studentId) ?: throw StudentNotFound()
        val slot = slots.lockById(unlocked.targetSlotId) ?: throw SlotNotFound()
        val request = requests.lockById(requestId) ?: throw MakeupRequestNotFound()

        request.approve(by = actorId, at = clock.instant(), now = now)
        val lesson = request.lessonToBook
        val occupancy = bookings.occupancyOn(slot.id, lesson.date)
        val requestDate = request.createdAt.atZone(WorkshopTime.ZONE).toLocalDate()
        requireValidTarget(
            targetLesson(slot, lesson.date, occupancy),
            busyDates.between(student, lesson.date, lesson.date, now),
            horizonEnd(requestDate, settings.get().makeupHorizonDays),
            student.lastLessonDate,
            now,
        )
        requireFreePlace(Slot.CAPACITY, occupancy)

        val booking = bookings.createMakeup(request.studentId, slot.id, lesson.date, request.originalBookingId)
        request.attachMakeupBooking(booking.id)
        requests.save(request)
        return ApprovedMakeup(detailAt(requestId, now), booking)
    }

    @Transactional
    fun reject(requestId: Long, reason: String, actorId: Long): MakeupRequestView {
        val now = WorkshopTime.now(clock)
        val request = requests.lockById(requestId) ?: throw MakeupRequestNotFound()
        request.reject(reason, by = actorId, at = clock.instant(), now = now)
        requests.save(request)
        return detailAt(requestId, now)
    }

    /** No horizon (DI-146) and no slot lock: a counter-proposal takes no place, the student's answer decides it. */
    @Transactional
    fun counterPropose(requestId: Long, proposedSlotId: Long, proposedDate: LocalDate, actorId: Long): MakeupRequestView {
        val now = WorkshopTime.now(clock)
        val unlocked = requests.findById(requestId) ?: throw MakeupRequestNotFound()
        val student = students.lockById(unlocked.studentId) ?: throw StudentNotFound()
        val request = requests.lockById(requestId) ?: throw MakeupRequestNotFound()
        val slot = slots.findById(proposedSlotId) ?: throw SlotNotFound()

        request.counterPropose(
            slotId = slot.id,
            date = proposedDate,
            startsAt = LocalDateTime.of(proposedDate, slot.startTime),
            ttlHours = settings.get().counterProposalTtlHours.toLong(),
            by = actorId,
            at = clock.instant(),
            now = now,
        )
        val occupancy = bookings.occupancyOn(slot.id, proposedDate)
        requireValidTarget(
            targetLesson(slot, proposedDate, occupancy),
            busyDates.between(student, proposedDate, proposedDate, now),
            horizonEnd = null,
            lastLessonDate = student.lastLessonDate,
            now = now,
        )
        requireFreePlace(Slot.CAPACITY, occupancy)
        requests.save(request)
        notifyAfterCommit(request)
        return detailAt(requestId, now)
    }

    private fun notifyAfterCommit(request: MakeupRequest) {
        val account = accounts.findById(request.studentId) ?: throw StudentNotFound()
        val notice = CounterProposalNotice(
            to = account.email,
            studentName = account.name,
            proposedDate = checkNotNull(request.proposedDate),
            startTime = checkNotNull(request.proposedStartsAt).toLocalTime(),
            expiresAt = checkNotNull(request.expiresAt),
        )
        // Sent only after the commit: an email cannot be recalled, and a failed one must not undo the proposal (RF-57).
        afterCommit.run {
            try {
                sender.send(notice)
            } catch (e: Exception) {
                log.error("Could not send the counter-proposal email of request {}", request.id, e)
            }
        }
    }

    private fun targetLesson(slot: Slot, date: LocalDate, occupancy: Int) = TargetLesson(
        slot.id, slot.dayOfWeek, slot.active, date, slot.startTime, slot.endTime, occupancy, closures.exists(slot.id, date),
    )

    private fun detailAt(requestId: Long, now: LocalDateTime): MakeupRequestView =
        checkNotNull(queries.findDetail(requestId)) { "Request $requestId disappeared" }.viewAt(now)
}
