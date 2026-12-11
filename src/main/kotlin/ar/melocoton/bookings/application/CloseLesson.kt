package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.ClosureDropIn
import ar.melocoton.bookings.application.port.LessonClosureQueries
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.LessonClosure
import ar.melocoton.bookings.domain.NewLessonClosure
import ar.melocoton.bookings.domain.RollingWindow
import ar.melocoton.bookings.domain.closureReason
import ar.melocoton.bookings.domain.requireClosable
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.RequestCloseReason
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.SlotNotFound
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/**
 * What closing a lesson did: the closure, how many bookings of each type it cancelled, how many open requests it
 * closed, and the drop-in students to warn (CU-19 4c). [fixedBookings] is also the number of exceptional make-ups
 * the closure grants: each cancelled fixed booking is the grant itself (DI-202).
 */
data class LessonClosureResult(
    val closure: LessonClosure,
    val fixedBookings: Int,
    val makeupBookings: Int,
    val dropInBookings: Int,
    val makeupRequests: Int,
    val dropIns: List<ClosureDropIn>,
)

/**
 * CU-19, RF-51, RN-17, D-47, D-48, DI-198: the lead teacher closes a lesson. In one transaction it stores the closure,
 * cancels every scheduled booking of the lesson with [CancellationReason.WORKSHOP_CLOSURE] and closes the open requests
 * that would book it. If anything fails, the lesson stays open (ARQ F9). A closure is never undone (D-48).
 *
 * The cancellation is never late (RN-08), so a cancelled make-up leaves its original absence recoverable and the
 * month's entitlement is returned. A booking already marked Ausente keeps its mark: only scheduled ones are cancelled
 * (DI-213). Payments are not touched.
 *
 * Before closing, the fixed students of the slot get the booking they are still missing up to this date. Between a
 * month rollover (or a horizon increase, DI-196) and the nightly job the window can end later than the generated
 * bookings; without this step such a student would have nothing to cancel, and afterwards generation skips the closed
 * date, so they would lose the class silently.
 *
 * Lock order: the students ascending, then the slot, then the lesson's bookings, then the students' open requests.
 * The students come from plain reads (fixed students, scheduled bookings of the lesson, open requests that target
 * it), taken before any lock. A booking that arrives between those reads and the slot lock cannot deadlock with
 * this: every path that changes a booking of this lesson (drop-in, make-up approval, fixed assignment, cancellation)
 * takes student, then slot, then booking, so nobody holds a booking or request row of this slot while waiting for the
 * slot. The slot lock then also decides the race: a drop-in or an approval that gets the slot afterwards finds the
 * closure and fails with `lesson_already_closed` or `invalid_target`.
 *
 * Accepted race: a pending request or counter-proposal created in the same instant as the closure can slip through,
 * because requesting and counter-proposing take no slot lock (CU-07 5a). It is harmless: approving and accepting
 * check the closure again under the slot lock, and the request expires when the lesson starts. A slot deactivation
 * accepts the same gap.
 */
@Service
class CloseLesson(
    private val slots: SlotRepository,
    private val students: StudentRepository,
    private val bookings: BookingRepository,
    private val makeupRequests: MakeupRequestRepository,
    private val closures: LessonClosureRepository,
    private val queries: LessonClosureQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    private val cancellation = FutureBookingCancellation(bookings, makeupRequests)
    private val generation = FixedBookingGeneration(bookings, closures)

    @Transactional
    fun close(slotId: Long, lessonDate: LocalDate, rawReason: String, actorId: Long): LessonClosureResult {
        val reason = closureReason(rawReason)
        val now = WorkshopTime.now(clock)
        val at = clock.instant()
        if (slots.findById(slotId) == null) throw SlotNotFound()

        val studentIds = (
            students.findIdsByFixedSlot(slotId) + bookings.findScheduledStudentIdsOn(slotId, lessonDate) +
                makeupRequests.findOpenStudentIdsTargetingLesson(slotId, lessonDate)
            ).toSortedSet()
        val lockedStudents = studentIds.map { students.lockById(it) ?: throw StudentNotFound() }

        val slot = slots.lockById(slotId) ?: throw SlotNotFound()
        val windowEnd = RollingWindow.endDate(now.toLocalDate(), settings.get().makeupHorizonDays)
        requireClosable(
            slotActive = slot.active,
            slotDay = slot.dayOfWeek,
            slotStartTime = slot.startTime,
            lessonDate = lessonDate,
            alreadyClosed = closures.exists(slotId, lessonDate),
            windowEnd = windowEnd,
            now = now,
        )

        lockedStudents.filter { it.fixedSlotId == slotId && it.hasFixedSlotToFill }
            .forEach { generation.generate(it, slot, now, windowEnd = lessonDate) }
        val dropIns = queries.findDropIns(slotId, lessonDate)

        val closure = closures.create(NewLessonClosure(slotId, lessonDate, reason, actorId, at))
        val cancelled = cancellation.cancel(
            bookings.lockScheduledByLesson(slotId, lessonDate), mapOf(slotId to slot.startTime),
            CancellationReason.WORKSHOP_CLOSURE, now, at,
        )
        val closedRequests = studentIds.count {
            cancellation.closeOpenRequest(
                it, RequestCloseReason.WORKSHOP_CLOSURE, now, at, onlyTargeting = slotId, onlyOn = lessonDate,
            )
        }
        return LessonClosureResult(closure, cancelled.fixed, cancelled.makeup, cancelled.dropIn, closedRequests, dropIns)
    }
}
