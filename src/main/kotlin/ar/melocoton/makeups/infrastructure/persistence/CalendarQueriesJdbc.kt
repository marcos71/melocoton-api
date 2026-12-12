package ar.melocoton.makeups.infrastructure.persistence

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.MakeupCandidateKind
import ar.melocoton.bookings.domain.makeupCandidateKind
import ar.melocoton.makeups.application.port.CalendarBookingRow
import ar.melocoton.makeups.application.port.CalendarQueries
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalTime

/**
 * Adapter of [CalendarQueries]. It joins `booking`, `slot`, `lesson_closure` and the original `booking` of a make-up (DI-21: a
 * composed screen read lives in the module that shows it), a coupling to their schema covered by the
 * integration tests (DI-60).
 */
@Repository
class CalendarQueriesJdbc(private val jdbc: JdbcTemplate) : CalendarQueries {

    override fun findBookings(studentId: Long, from: LocalDate, to: LocalDate): List<CalendarBookingRow> =
        jdbc.query(
            """SELECT b.id, b.lesson_date, s.start_time, s.end_time, b.type, b.status, b.cancellation_reason,
                      lc.reason AS closure_reason, b.original_booking_id, ob.lesson_date AS original_lesson_date,
                      ob.type AS original_type, ob.cancellation_reason AS original_cancellation_reason
               FROM booking b
               JOIN slot s ON s.id = b.slot_id
               LEFT JOIN booking ob ON ob.id = b.original_booking_id
               LEFT JOIN lesson_closure lc ON lc.slot_id = b.slot_id AND lc.lesson_date = b.lesson_date AND b.cancellation_reason = ?
               WHERE b.student_id = ? AND b.lesson_date BETWEEN ? AND ?
               ORDER BY b.lesson_date, s.start_time, b.id""",
            ROW,
            CancellationReason.WORKSHOP_CLOSURE.name, studentId, from, to,
        )

    private companion object {
        val ROW = RowMapper { rs, _ ->
            CalendarBookingRow(
                id = rs.getLong("id"),
                lessonDate = rs.getObject("lesson_date", LocalDate::class.java),
                startTime = rs.getObject("start_time", LocalTime::class.java),
                endTime = rs.getObject("end_time", LocalTime::class.java),
                type = BookingType.valueOf(rs.getString("type")),
                status = BookingStatus.valueOf(rs.getString("status")),
                cancellationReason = rs.getString("cancellation_reason")?.let { CancellationReason.valueOf(it) },
                closureReason = rs.getString("closure_reason"),
                originalBookingId = rs.getObject("original_booking_id", Long::class.javaObjectType),
                originalLessonDate = rs.getObject("original_lesson_date", LocalDate::class.java),
                originalKind = rs.originalKind(),
            )
        }

        /** Null when the booking has no original: [makeupCandidateKind] would answer ABSENCE for it (DI-243). */
        fun ResultSet.originalKind(): MakeupCandidateKind? {
            val originalType = getString("original_type") ?: return null
            val originalReason = getString("original_cancellation_reason")?.let { CancellationReason.valueOf(it) }
            return makeupCandidateKind(BookingType.valueOf(originalType), originalReason)
        }
    }
}
