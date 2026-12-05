package ar.melocoton.students.application.port

import ar.melocoton.students.domain.WithdrawalCloseReason
import ar.melocoton.students.domain.WithdrawalRequestStatus
import java.time.Instant

/** A withdrawal request with the name of its student. */
data class WithdrawalRequestRow(
    val id: Long,
    val studentId: Long,
    val studentName: String,
    val status: WithdrawalRequestStatus,
    val reason: String?,
    val createdAt: Instant,
    val resolvedAt: Instant?,
    val closeReason: WithdrawalCloseReason?,
)

/** A withdrawal request with the contact data the lead teacher needs to decide (CU-11 variant a). */
data class WithdrawalRequestDetail(val request: WithdrawalRequestRow, val studentPhone: String)
