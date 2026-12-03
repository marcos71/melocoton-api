package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingNotFound
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.YearMonth

/** A cancelled make-up and whether the month's entitlement went back to the student (RN-08). */
data class CancelledMakeup(val booking: Booking, val entitlementRestored: Boolean)

/**
 * CU-09: a make-up is cancelled by its student or by the lead teacher (RF-18, RF-19, RN-08, DI-22).
 * Cancelling at least 24 hours ahead returns the month's entitlement; a late cancellation needs confirmation
 * and loses the original absence, whoever cancels.
 *
 * Lock order: the student, the slot, the booking, the original absence, then the request. The booking is
 * first read without a lock only to learn which student and slot to lock; its state is checked on the locked row.
 */
@Service
class CancelMakeup(
    private val students: StudentRepository,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val requests: MakeupRequestRepository,
    private val clock: Clock,
) {

    @Transactional
    fun cancelOwn(studentId: Long, bookingId: Long, acceptLateCancellation: Boolean): CancelledMakeup =
        cancel(bookingId, CancellationReason.STUDENT, acceptLateCancellation, ownerId = studentId)

    @Transactional
    fun cancelAsTeacher(bookingId: Long, acceptLateCancellation: Boolean): CancelledMakeup =
        cancel(bookingId, CancellationReason.TEACHER, acceptLateCancellation, ownerId = null)

    private fun cancel(bookingId: Long, reason: CancellationReason, acceptLate: Boolean, ownerId: Long?): CancelledMakeup {
        val now = WorkshopTime.now(clock)
        val unlocked = bookings.findById(bookingId) ?: throw BookingNotFound()
        ownerId?.let(unlocked::requireOwnedBy)
        students.lockById(unlocked.studentId) ?: throw StudentNotFound()
        val slot = checkNotNull(slots.lockById(unlocked.slotId)) { "Slot ${unlocked.slotId} of booking $bookingId disappeared" }
        val booking = bookings.lockById(bookingId) ?: throw BookingNotFound()

        val restored = booking.cancelMakeup(reason, slot.startTime, acceptLate, now)
        bookings.save(booking)
        carryResultToOriginal(booking)
        requests.lockByMakeupBookingId(bookingId)?.let {
            it.closeBecauseBookingCancelled(clock.instant())
            requests.save(it)
        }
        return CancelledMakeup(booking, entitlementRestored = restored)
    }

    /** RN-10, RN-01: a late cancellation loses the original absence and the month's other recoverable ones. */
    private fun carryResultToOriginal(makeup: Booking) {
        val originalId = checkNotNull(makeup.originalBookingId) { "Make-up ${makeup.id} has no original booking" }
        val original = checkNotNull(bookings.lockById(originalId)) { "Original booking $originalId of make-up ${makeup.id} disappeared" }
        val consumed = original.applyMakeupResult(makeup)
        bookings.save(original)
        if (consumed) bookings.markNotRecoverableInMonth(original.studentId, YearMonth.from(original.lessonDate))
    }
}
