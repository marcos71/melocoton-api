package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.requireFreePlace
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequest
import ar.melocoton.makeups.domain.MakeupRequestNotFound
import ar.melocoton.makeups.domain.TargetLesson
import ar.melocoton.makeups.domain.horizonEnd
import ar.melocoton.makeups.domain.requireValidTarget
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotNotFound
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * CU-07: a student, or the lead teacher on their behalf, requests a make-up (RF-14), and cancels a pending
 * request (RF-47). Nothing here takes a place: a pending request reserves nothing, so the slot is not locked
 * (CU-07 5a); capacity is decided again when the request is approved.
 *
 * Lock order: the student, then their open request.
 */
@Service
class RequestMakeup(
    private val students: StudentRepository,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val closures: LessonClosureRepository,
    private val requests: MakeupRequestRepository,
    private val queries: MakeupRequestQueries,
    private val settings: SettingsRepository,
    private val eligibility: AbsenceEligibility,
    private val busyDates: StudentBusyDates,
    private val clock: Clock,
) {

    @Transactional
    fun request(
        studentId: Long,
        originalBookingId: Long,
        targetSlotId: Long,
        targetDate: LocalDate,
        actorId: Long,
    ): MakeupRequestView {
        val now = WorkshopTime.now(clock)
        val student = students.lockById(studentId) ?: throw StudentNotFound()
        student.requireCanRequestMakeup()
        val original = eligibility.ownedBooking(studentId, originalBookingId)
        eligibility.requireEligible(studentId, original, hasOpenRequest = expireOpenRequestIfDue(studentId, now), now = now)

        val slot = slots.findById(targetSlotId) ?: throw SlotNotFound()
        val occupancy = bookings.occupancyOn(slot.id, targetDate)
        val target = TargetLesson(
            slot.id, slot.dayOfWeek, slot.active, targetDate, slot.startTime, slot.endTime, occupancy, closures.exists(slot.id, targetDate),
        )
        val busy = busyDates.between(student, targetDate, targetDate, now)
        requireValidTarget(
            target, busy, horizonEnd(now.toLocalDate(), settings.get().makeupHorizonDays), student.lastLessonDate, now,
        )
        requireFreePlace(Slot.CAPACITY, occupancy)

        val created = requests.create(studentId, originalBookingId, targetSlotId, targetDate, actorId, clock.instant())
        return detailAt(created.id, now)
    }

    @Transactional
    fun cancelOwn(studentId: Long, requestId: Long): MakeupRequestView =
        cancel(requestId, actorId = studentId) { it.requireOwnedBy(studentId) }

    @Transactional
    fun cancelForStudent(requestId: Long, actorId: Long): MakeupRequestView = cancel(requestId, actorId) {}

    private fun cancel(requestId: Long, actorId: Long, requireAllowed: (MakeupRequest) -> Unit): MakeupRequestView {
        val now = WorkshopTime.now(clock)
        val request = requests.lockById(requestId) ?: throw MakeupRequestNotFound()
        requireAllowed(request)
        request.cancel(by = actorId, at = clock.instant(), now = now)
        requests.save(request)
        return detailAt(requestId, now)
    }

    /** DI-151: an open request that is already due must not block a new one; its expiry is persisted here. */
    private fun expireOpenRequestIfDue(studentId: Long, now: LocalDateTime): Boolean {
        val open = requests.lockOpenByStudent(studentId) ?: return false
        if (open.expireIfDue(now, clock.instant())) requests.save(open)
        return open.isOpen(now)
    }

    private fun detailAt(requestId: Long, now: LocalDateTime): MakeupRequestView =
        checkNotNull(queries.findDetail(requestId)) { "Request $requestId disappeared" }.viewAt(now)
}
