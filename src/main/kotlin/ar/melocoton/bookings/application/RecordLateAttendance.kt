package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingNotFound
import ar.melocoton.shared.domain.WorkshopTime
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * DI-106: a teacher records the attendance of an unrecorded booking whose lesson was in the last 30 days.
 *
 * Locks only the booking: capacity does not apply (DI-98), so there is no slot lock. Iteration 6 adds the
 * make-up consequence (the original absence becomes Recuperada) and will lock the student first (DI-55).
 */
@Service
class RecordLateAttendance(
    private val bookings: BookingRepository,
    private val clock: Clock,
) {
    @Transactional
    fun record(bookingId: Long, mark: AttendanceMark, actorId: Long): Booking {
        val instant = clock.instant()
        val now = WorkshopTime.now(clock)

        val booking = bookings.lockById(bookingId) ?: throw BookingNotFound()
        booking.recordLateAttendance(mark, actorId, now, instant)
        bookings.save(booking)
        return booking
    }
}
