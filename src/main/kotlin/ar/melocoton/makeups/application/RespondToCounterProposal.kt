package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequestNotFound
import ar.melocoton.makeups.domain.MakeupRequestStatusConflict
import ar.melocoton.makeups.domain.TargetLesson
import ar.melocoton.makeups.domain.isValidTarget
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.SlotNotFound
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/** The result of accepting a counter-proposal: the request as it is now, and the booking when the lesson was still valid. */
data class CounterProposalAnswer(val request: MakeupRequestView, val booking: Booking?)

/**
 * CU-08 3c: the student answers the teacher's counter-proposal (RF-44, DI-144).
 *
 * Accepting books the proposed lesson even when it filled up meanwhile (DI-142): this departs from CP-10 and
 * RF-44 on purpose, like the fixed students' overbooked lessons (DI-43). Only a lesson that is no longer valid
 * closes the request as TARGET_UNAVAILABLE.
 *
 * Lock order of an acceptance: student, then the proposed slot, then the request (DI-55). The request is first
 * read without a lock only to learn which student and slot to lock; the state is checked on the locked row.
 */
@Service
class RespondToCounterProposal(
    private val students: StudentRepository,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val closures: LessonClosureRepository,
    private val requests: MakeupRequestRepository,
    private val queries: MakeupRequestQueries,
    private val busyDates: StudentBusyDates,
    private val clock: Clock,
) {

    @Transactional
    fun accept(studentId: Long, requestId: Long): CounterProposalAnswer {
        val now = WorkshopTime.now(clock)
        val unlocked = requests.findById(requestId) ?: throw MakeupRequestNotFound()
        unlocked.requireOwnedBy(studentId)
        val student = students.lockById(studentId) ?: throw StudentNotFound()
        val slot = slots.lockById(unlocked.lessonToBook.slotId) ?: throw SlotNotFound()
        val request = requests.lockById(requestId) ?: throw MakeupRequestNotFound()

        val lesson = request.lessonToBook
        // The teacher can counter-propose between the read and the lock: then the slot locked is not the proposed one.
        if (lesson.slotId != slot.id) throw MakeupRequestStatusConflict(CHANGED_MESSAGE)
        val target = TargetLesson(
            slot.id, slot.dayOfWeek, slot.active, lesson.date, slot.startTime, slot.endTime, bookings.occupancyOn(slot.id, lesson.date),
            closures.exists(slot.id, lesson.date),
        )
        val valid = isValidTarget(
            target, busyDates.between(student, lesson.date, lesson.date, now), horizonEnd = null, lastLessonDate = student.lastLessonDate, now,
        )

        val approved = request.accept(valid, by = studentId, at = clock.instant(), now = now)
        val booking = if (approved) {
            bookings.createMakeup(studentId, slot.id, lesson.date, request.originalBookingId)
                .also { request.attachMakeupBooking(it.id) }
        } else {
            null
        }
        requests.save(request)
        return CounterProposalAnswer(detailAt(requestId, now), booking)
    }

    @Transactional
    fun reject(studentId: Long, requestId: Long): MakeupRequestView {
        val now = WorkshopTime.now(clock)
        val request = requests.lockById(requestId) ?: throw MakeupRequestNotFound()
        request.requireOwnedBy(studentId)
        request.rejectCounterProposal(by = studentId, at = clock.instant(), now = now)
        requests.save(request)
        return detailAt(requestId, now)
    }

    private fun detailAt(requestId: Long, now: LocalDateTime): MakeupRequestView =
        checkNotNull(queries.findDetail(requestId)) { "Request $requestId disappeared" }.viewAt(now)

    private companion object {
        const val CHANGED_MESSAGE = "La solicitud cambió. Volvé a intentarlo."
    }
}
