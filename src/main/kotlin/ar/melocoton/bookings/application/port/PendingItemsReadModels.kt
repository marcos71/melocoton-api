package ar.melocoton.bookings.application.port

import java.time.LocalDate
import java.time.LocalTime

/** A booking whose attendance was never recorded, with its lesson and student, as the query returns it (DI-94). */
data class UnrecordedBookingRow(
    val bookingId: Long,
    val lessonDate: LocalDate,
    val slotId: Long,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val studentId: Long,
    val studentName: String,
    val studentPhone: String,
)

/** The Pendientes read. Each group is a named property so later groups can be added beside it (DI-96). */
data class PendingItems(val unrecordedBookings: List<UnrecordedBookingRow>) {
    val total: Int get() = unrecordedBookings.size
}
