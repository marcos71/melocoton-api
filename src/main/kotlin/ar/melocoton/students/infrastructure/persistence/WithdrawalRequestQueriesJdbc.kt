package ar.melocoton.students.infrastructure.persistence

import ar.melocoton.students.application.port.WithdrawalRequestDetail
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import ar.melocoton.students.application.port.WithdrawalRequestRow
import ar.melocoton.students.domain.WithdrawalCloseReason
import ar.melocoton.students.domain.WithdrawalRequestStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository

/** Adapter of [WithdrawalRequestQueries]: reads `withdrawal_request` joined with the student's account (DI-60). */
@Repository
class WithdrawalRequestQueriesJdbc(private val jdbc: JdbcTemplate) : WithdrawalRequestQueries {

    override fun findPending(): List<WithdrawalRequestRow> = jdbc.query(
        "$SELECT WHERE r.status = ? ORDER BY r.created_at, r.id",
        ROW,
        WithdrawalRequestStatus.PENDING.name,
    )

    override fun findByStudent(studentId: Long): List<WithdrawalRequestRow> =
        jdbc.query("$SELECT WHERE r.student_id = ? ORDER BY r.created_at DESC, r.id DESC", ROW, studentId)

    override fun findDetail(requestId: Long): WithdrawalRequestDetail? = jdbc.query(
        "$SELECT WHERE r.id = ?",
        { rs, _ -> WithdrawalRequestDetail(ROW.mapRow(rs, 0), rs.getString("student_phone")) },
        requestId,
    ).singleOrNull()

    private companion object {
        const val SELECT =
            """SELECT r.id, r.student_id, r.status, r.reason, r.created_at, r.close_reason, r.resolved_at,
                      u.name AS student_name, u.phone AS student_phone
               FROM withdrawal_request r JOIN app_user u ON u.id = r.student_id"""

        val ROW = RowMapper<WithdrawalRequestRow> { rs, _ ->
            WithdrawalRequestRow(
                id = rs.getLong("id"),
                studentId = rs.getLong("student_id"),
                studentName = rs.getString("student_name"),
                status = WithdrawalRequestStatus.valueOf(rs.getString("status")),
                reason = rs.getString("reason"),
                createdAt = rs.getRequiredInstant("created_at"),
                resolvedAt = rs.getInstant("resolved_at"),
                closeReason = rs.getString("close_reason")?.let(WithdrawalCloseReason::valueOf),
            )
        }
    }
}
