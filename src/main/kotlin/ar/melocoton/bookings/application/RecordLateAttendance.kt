package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingNotFound
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * DI-106: a teacher records the attendance of an unrecorded booking whose lesson was in the last 30 days.
 *
 * Lock order: the student (DI-55), the booking, then the original booking of a make-up. There is no slot
 * lock because capacity does not apply (DI-98). The result of a make-up reaches its original absence: a
 * late Presente makes it up, a late Ausente loses it (D-37).
 */
@Service
class RecordLateAttendance(
    private val students: StudentRepository,
    private val bookings: BookingRepository,
    private val clock: Clock,
) {
    @Transactional
    fun record(bookingId: Long, mark: AttendanceMark, actorId: Long): Booking {
        val instant = clock.instant()
        val now = WorkshopTime.now(clock)

        val studentId = (bookings.findById(bookingId) ?: throw BookingNotFound()).studentId
        checkNotNull(students.lockById(studentId)) { "Student $studentId of booking $bookingId disappeared" }
        val booking = bookings.lockById(bookingId) ?: throw BookingNotFound()
        booking.recordLateAttendance(mark, actorId, now, instant)
        bookings.save(booking)
        bookings.applyMakeupResultToOriginal(booking)
        return booking
    }
}
