package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.PendingItemsQueries
import ar.melocoton.bookings.application.port.UnrecordedBookingRow
import ar.melocoton.bookings.domain.BookingStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalTime

/**
 * Adapter of [PendingItemsQueries]. It joins `booking`, `slot` and `app_user` (DI-21: a composed screen read
 * lives in the module that shows it), a coupling to their schema covered by the integration tests (DI-60).
 */
@Repository
class PendingItemsQueriesJdbc(private val jdbc: JdbcTemplate) : PendingItemsQueries {

    override fun findUnrecordedBookings(fromDate: LocalDate, lastClosedDate: LocalDate): List<UnrecordedBookingRow> =
        jdbc.query(
            """SELECT b.id, b.lesson_date, b.slot_id, sl.start_time, sl.end_time, b.student_id, u.name, u.phone
               FROM booking b
               JOIN slot sl ON sl.id = b.slot_id
               JOIN app_user u ON u.id = b.student_id
               WHERE b.status IN (?, ?) AND b.lesson_date BETWEEN ? AND ?
               ORDER BY b.lesson_date DESC, sl.start_time DESC, lower(u.name), b.id""",
            ROW,
            BookingStatus.UNRECORDED.name, BookingStatus.SCHEDULED.name, fromDate, lastClosedDate,
        )

    private companion object {
        val ROW = RowMapper { rs, _ ->
            UnrecordedBookingRow(
                bookingId = rs.getLong("id"),
                lessonDate = rs.getObject("lesson_date", LocalDate::class.java),
                slotId = rs.getLong("slot_id"),
                startTime = rs.getObject("start_time", LocalTime::class.java),
                endTime = rs.getObject("end_time", LocalTime::class.java),
                studentId = rs.getLong("student_id"),
                studentName = rs.getString("name"),
                studentPhone = rs.getString("phone"),
            )
        }
    }
}
