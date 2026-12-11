package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.ClosureDropIn
import ar.melocoton.bookings.application.port.LessonClosureImpactRows
import ar.melocoton.bookings.application.port.LessonClosureQueries
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.makeups.domain.MakeupRequestStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Adapter of [LessonClosureQueries]. It reads `booking`, `makeup_request` and `app_user` read-only (DI-60). */
@Repository
class LessonClosureQueriesJdbc(private val jdbc: JdbcTemplate) : LessonClosureQueries {

    override fun findImpact(slotId: Long, lessonDate: LocalDate, at: Instant): LessonClosureImpactRows {
        val countsByType = jdbc.query(
            "SELECT type, count(*) AS total FROM booking WHERE slot_id = ? AND lesson_date = ? AND status = ? GROUP BY type",
            { rs, _ -> rs.getString("type") to rs.getInt("total") },
            slotId, lessonDate, BookingStatus.SCHEDULED.name,
        ).toMap()
        return LessonClosureImpactRows(
            fixedBookings = countsByType[BookingType.FIXED.name] ?: 0,
            makeupBookings = countsByType[BookingType.MAKEUP.name] ?: 0,
            openRequests = countOpenRequests(slotId, lessonDate, at),
            dropIns = findDropIns(slotId, lessonDate),
        )
    }

    private fun countOpenRequests(slotId: Long, lessonDate: LocalDate, at: Instant): Int = jdbc.queryForObject(
        """SELECT count(*) FROM makeup_request
           WHERE (status = ? AND target_slot_id = ? AND target_date = ?)
              OR (status = ? AND proposed_slot_id = ? AND proposed_date = ? AND expires_at > ?)""",
        Int::class.java,
        MakeupRequestStatus.PENDING.name, slotId, lessonDate,
        MakeupRequestStatus.COUNTER_PROPOSED.name, slotId, lessonDate, OffsetDateTime.ofInstant(at, ZoneOffset.UTC),
    ) ?: 0

    override fun findDropIns(slotId: Long, lessonDate: LocalDate): List<ClosureDropIn> = jdbc.query(
        """SELECT u.id, u.name, u.phone FROM booking b JOIN app_user u ON u.id = b.student_id
           WHERE b.slot_id = ? AND b.lesson_date = ? AND b.type = ? AND b.status = ?
           ORDER BY lower(u.name), u.id""",
        { rs, _ -> ClosureDropIn(rs.getLong("id"), rs.getString("name"), rs.getString("phone")) },
        slotId, lessonDate, BookingType.DROP_IN.name, BookingStatus.SCHEDULED.name,
    )
}
