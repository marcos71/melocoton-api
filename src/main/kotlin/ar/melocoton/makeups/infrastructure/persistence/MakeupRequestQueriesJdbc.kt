package ar.melocoton.makeups.infrastructure.persistence

import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.makeupCandidateKind
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRow
import ar.melocoton.makeups.domain.MakeupRequestStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.LocalTime

/**
 * Adapter of [MakeupRequestQueries]. It joins `makeup_request`, `slot`, `app_user` and the original `booking`
 * (DI-21: a composed screen read lives in the module that shows it), a coupling to their schema covered by
 * the integration tests (DI-60).
 */
@Repository
class MakeupRequestQueriesJdbc(private val jdbc: JdbcTemplate) : MakeupRequestQueries {

    override fun findPending(): List<MakeupRequestRow> =
        select("r.status = ?", "ORDER BY r.target_date, ts.start_time, r.id", MakeupRequestStatus.PENDING.name)

    override fun findByStudent(studentId: Long): List<MakeupRequestRow> =
        select("r.student_id = ?", "ORDER BY r.created_at DESC, r.id DESC", studentId)

    override fun findOpenByStudent(studentId: Long): MakeupRequestRow? =
        select(
            "r.student_id = ? AND r.status IN (?, ?)", "",
            studentId, MakeupRequestStatus.PENDING.name, MakeupRequestStatus.COUNTER_PROPOSED.name,
        ).singleOrNull()

    override fun findDetail(requestId: Long): MakeupRequestRow? =
        select("r.id = ?", "", requestId).singleOrNull()

    private fun select(condition: String, order: String, vararg args: Any): List<MakeupRequestRow> =
        jdbc.query(
            """SELECT $REQUEST_COLUMNS, u.name AS student_name, ob.lesson_date AS original_lesson_date,
                      ob.type AS original_type, ob.cancellation_reason AS original_cancellation_reason,
                      os.start_time AS original_start_time, ts.end_time AS target_end_time,
                      ps.end_time AS proposed_end_time
               FROM $REQUEST_JOINS
               JOIN app_user u ON u.id = r.student_id
               JOIN booking ob ON ob.id = r.original_booking_id
               JOIN slot os ON os.id = ob.slot_id
               WHERE $condition $order""",
            ROW,
            *args,
        )

    private companion object {
        val ROW = RowMapper { rs, _ ->
            MakeupRequestRow(
                request = rs.toMakeupRequest(),
                studentName = rs.getString("student_name"),
                originalLessonDate = rs.getObject("original_lesson_date", LocalDate::class.java),
                originalStartTime = rs.getObject("original_start_time", LocalTime::class.java),
                targetEndTime = rs.getObject("target_end_time", LocalTime::class.java),
                proposedEndTime = rs.getObject("proposed_end_time", LocalTime::class.java),
                originalKind = makeupCandidateKind(
                    BookingType.valueOf(rs.getString("original_type")),
                    rs.getString("original_cancellation_reason")?.let(CancellationReason::valueOf),
                ),
            )
        }
    }
}
