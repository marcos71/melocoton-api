package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.Booking
import java.time.YearMonth

/**
 * Carries the attendance result of a make-up to its original absence (RN-10, D-37, DI-106): the original is
 * made up or lost, and when the make-up consumed the month's entitlement the month's other recoverable
 * absences are lost too (RN-01). Does nothing for a booking that is not a make-up.
 *
 * Must run inside the transaction that holds the student's lock. For `bookings` use cases only: other modules
 * repeat these port calls instead of importing this helper (DI-21).
 */
internal fun BookingRepository.applyMakeupResultToOriginal(makeup: Booking) {
    val originalId = makeup.originalBookingId ?: return
    val original = checkNotNull(lockById(originalId)) { "Original booking $originalId of make-up ${makeup.id} disappeared" }
    val consumed = original.applyMakeupResult(makeup)
    save(original)
    if (consumed) markNotRecoverableInMonth(original.studentId, YearMonth.from(original.lessonDate))
}
