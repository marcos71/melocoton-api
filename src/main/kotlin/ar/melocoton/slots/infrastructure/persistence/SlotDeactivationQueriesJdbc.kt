package ar.melocoton.slots.infrastructure.persistence

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.slots.application.port.AffectedFixedStudent
import ar.melocoton.slots.application.port.AffectedLesson
import ar.melocoton.slots.application.port.AffectedStudent
import ar.melocoton.slots.application.port.SlotDeactivationQueries
import ar.melocoton.slots.application.port.SlotDeactivationRows
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate

/** Adapter of [SlotDeactivationQueries]. It reads `student`, `app_user`, `booking`, `makeup_request` and `withdrawal_request` read-only (DI-60). */
@Repository
class SlotDeactivationQueriesJdbc(private val jdbc: JdbcTemplate) : SlotDeactivationQueries {

    override fun findImpact(slotId: Long, fromDate: LocalDate): SlotDeactivationRows {
        val fixedStudents = jdbc.query(
            """SELECT u.id, u.name, u.phone, s.withdrawal_effective_date FROM app_user u JOIN student s ON s.user_id = u.id
               WHERE s.fixed_slot_id = ? ORDER BY lower(u.name), u.id""",
            FIXED_STUDENT_ROW,
            slotId,
        )
        val fixedBookingCount = jdbc.queryForObject(
            "SELECT count(*) FROM booking WHERE slot_id = ? AND type = ? AND status = ? AND lesson_date >= ?",
            Int::class.java, slotId, BookingType.FIXED.name, BookingStatus.SCHEDULED.name, fromDate,
        ) ?: 0
        return SlotDeactivationRows(
            fixedStudents = fixedStudents,
            fixedBookingCount = fixedBookingCount,
            makeupBookings = findBookings(slotId, BookingType.MAKEUP, fromDate),
            dropInBookings = findBookings(slotId, BookingType.DROP_IN, fromDate),
            openRequests = findOpenRequests(slotId, fromDate),
            pendingWithdrawalRequests = countPendingWithdrawalRequests(slotId),
        )
    }

    private fun countPendingWithdrawalRequests(slotId: Long): Int = jdbc.queryForObject(
        "SELECT count(*) FROM withdrawal_request w JOIN student s ON s.user_id = w.student_id WHERE s.fixed_slot_id = ? AND w.status = 'PENDING'",
        Int::class.java, slotId,
    ) ?: 0

    private fun findBookings(slotId: Long, type: BookingType, fromDate: LocalDate): List<AffectedLesson> = jdbc.query(
        """$LESSON_SELECT, b.lesson_date AS lesson_date FROM booking b JOIN app_user u ON u.id = b.student_id
           WHERE b.slot_id = ? AND b.type = ? AND b.status = ? AND b.lesson_date >= ?
           ORDER BY b.lesson_date, lower(u.name), u.id""",
        LESSON_ROW,
        slotId, type.name, BookingStatus.SCHEDULED.name, fromDate,
    )

    private fun findOpenRequests(slotId: Long, fromDate: LocalDate): List<AffectedLesson> = jdbc.query(
        """$LESSON_SELECT, CASE r.status WHEN 'PENDING' THEN r.target_date ELSE r.proposed_date END AS lesson_date
           FROM makeup_request r JOIN app_user u ON u.id = r.student_id
           WHERE (r.status = 'PENDING' AND r.target_slot_id = ?) OR (r.status = 'COUNTER_PROPOSED' AND r.proposed_slot_id = ?)
           ORDER BY lesson_date, lower(u.name), u.id""",
        LESSON_ROW,
        slotId, slotId,
    ).filter { it.lessonDate >= fromDate }

    private companion object {
        const val LESSON_SELECT = "SELECT u.id, u.name, u.phone"

        fun ResultSet.affectedStudent() = AffectedStudent(getLong("id"), getString("name"), getString("phone"))

        val FIXED_STUDENT_ROW = RowMapper { rs, _ ->
            AffectedFixedStudent(rs.affectedStudent(), rs.getObject("withdrawal_effective_date", LocalDate::class.java))
        }

        val LESSON_ROW = RowMapper { rs, _ -> AffectedLesson(rs.affectedStudent(), rs.getObject("lesson_date", LocalDate::class.java)) }
    }
}
