package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.TodayBookingRow
import ar.melocoton.bookings.application.port.TodayPieceRow
import ar.melocoton.bookings.application.port.TodayQueries
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.pieces.domain.PieceStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.time.LocalDate

/**
 * Adapter of [TodayQueries]. It joins `booking`, `app_user` and `payment`, and reads `piece` (DI-21: a composed
 * screen read lives in the module that shows it), so it needs no entity of another module. That is coupling to
 * their schema, accepted for composed reads and covered by the integration tests (DI-60). The payment is matched
 * by booking and student, so it uses `payment_student_ix` (RN-11).
 */
@Repository
class TodayQueriesJdbc(private val jdbc: JdbcTemplate) : TodayQueries {

    override fun findBookings(slotIds: Collection<Long>, lessonDate: LocalDate): List<TodayBookingRow> {
        if (slotIds.isEmpty()) return emptyList()
        return jdbc.query(
            """SELECT b.id, b.slot_id, b.lesson_date, b.type, b.status, b.student_id, u.name, u.phone,
                      (b.type = ? AND EXISTS (SELECT 1 FROM payment p WHERE p.booking_id = b.id AND p.student_id = b.student_id AND p.concept = ?)) AS prepaid
               FROM booking b JOIN app_user u ON u.id = b.student_id
               WHERE b.slot_id IN (${placeholders(slotIds)}) AND b.lesson_date = ? AND b.status <> ?
               ORDER BY lower(u.name), b.id""",
            BOOKING_ROW,
            BookingType.DROP_IN.name, PaymentConcept.DROP_IN_CLASS.name, *slotIds.toTypedArray(), lessonDate, BookingStatus.CANCELLED.name,
        )
    }

    override fun findActivePieces(studentIds: Collection<Long>): List<TodayPieceRow> {
        if (studentIds.isEmpty()) return emptyList()
        return jdbc.query(
            """SELECT id, student_id, name, status FROM piece
               WHERE student_id IN (${placeholders(studentIds)}) AND voided_at IS NULL AND status <> ?
               ORDER BY id""",
            PIECE_ROW,
            *studentIds.toTypedArray(), PieceStatus.FINISHED.name,
        )
    }

    private fun placeholders(values: Collection<*>) = values.joinToString(",") { "?" }

    private companion object {
        val BOOKING_ROW = RowMapper { rs, _ ->
            TodayBookingRow(
                id = rs.getLong("id"),
                slotId = rs.getLong("slot_id"),
                lessonDate = rs.getObject("lesson_date", LocalDate::class.java),
                type = BookingType.valueOf(rs.getString("type")),
                status = BookingStatus.valueOf(rs.getString("status")),
                studentId = rs.getLong("student_id"),
                studentName = rs.getString("name"),
                studentPhone = rs.getString("phone"),
                prepaid = rs.getBoolean("prepaid"),
            )
        }

        val PIECE_ROW = RowMapper { rs, _ ->
            TodayPieceRow(
                id = rs.getLong("id"),
                studentId = rs.getLong("student_id"),
                name = rs.getString("name"),
                status = PieceStatus.valueOf(rs.getString("status")),
            )
        }
    }
}
