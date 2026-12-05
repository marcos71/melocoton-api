package ar.melocoton.students.infrastructure.persistence

import ar.melocoton.students.domain.WithdrawalCloseReason
import ar.melocoton.students.domain.WithdrawalRequest
import ar.melocoton.students.domain.WithdrawalRequestStatus
import java.sql.ResultSet
import java.time.Instant
import java.time.OffsetDateTime

/** The columns of `withdrawal_request` the repository and the screen queries read, aliased as `r`. */
internal const val WITHDRAWAL_REQUEST_COLUMNS =
    "r.id, r.student_id, r.status, r.reason, r.created_by, r.created_at, r.close_reason, r.resolved_by, r.resolved_at"

internal fun ResultSet.toWithdrawalRequest() = WithdrawalRequest(
    id = getLong("id"),
    studentId = getLong("student_id"),
    status = WithdrawalRequestStatus.valueOf(getString("status")),
    reason = getString("reason"),
    createdBy = getLong("created_by"),
    createdAt = getRequiredInstant("created_at"),
    closeReason = getString("close_reason")?.let(WithdrawalCloseReason::valueOf),
    resolvedBy = getLong("resolved_by").takeUnless { wasNull() },
    resolvedAt = getInstant("resolved_at"),
)

internal fun ResultSet.getInstant(column: String): Instant? = getObject(column, OffsetDateTime::class.java)?.toInstant()

internal fun ResultSet.getRequiredInstant(column: String): Instant =
    checkNotNull(getInstant(column)) { "$column is never null" }
