package ar.melocoton.makeups.application.port

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.MakeupCandidateKind
import java.time.LocalDate
import java.time.LocalTime

/**
 * A booking of the calendar as stored, with its slot's times and, for a make-up, the date and kind of the absence it recovers.
 * [closureReason] is the teacher's reason when the booking was cancelled by a lesson closure (RF-51, D-47).
 */
data class CalendarBookingRow(
    val id: Long,
    val lessonDate: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val type: BookingType,
    val status: BookingStatus,
    val cancellationReason: CancellationReason?,
    val closureReason: String?,
    val originalBookingId: Long?,
    val originalLessonDate: LocalDate?,
    val originalKind: MakeupCandidateKind?,
)

/** Output port for the calendar screen (CU-06): a read composed from several tables. */
interface CalendarQueries {

    /** The student's bookings with a lesson date from [from] to [to], both inclusive, by date and start time. */
    fun findBookings(studentId: Long, from: LocalDate, to: LocalDate): List<CalendarBookingRow>
}
