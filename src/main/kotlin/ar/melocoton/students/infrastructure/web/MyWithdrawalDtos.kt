package ar.melocoton.students.infrastructure.web

import ar.melocoton.students.application.port.WithdrawalRequestRow
import ar.melocoton.students.domain.MAX_WITHDRAWAL_REASON_LENGTH
import ar.melocoton.students.domain.WithdrawalCloseReason
import ar.melocoton.students.application.MyWithdrawalRequests
import ar.melocoton.students.domain.WithdrawalRequest
import ar.melocoton.students.domain.WithdrawalRequestStatus
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

/** Body of the withdrawal request and of the direct withdrawal: an optional reason (DI-177). */
class WithdrawalReasonRequest(
    @field:Schema(maxLength = MAX_WITHDRAWAL_REASON_LENGTH, description = "Optional; blank counts as none")
    val reason: String? = null,
)

/** A withdrawal request as the student and the teacher see it. */
data class WithdrawalRequestResponse(
    val id: Long,
    val status: WithdrawalRequestStatus,
    val reason: String?,
    val createdAt: Instant,
    val resolvedAt: Instant?,
    @field:Schema(description = "CANCELLATION when the student took it back; ENROLLMENT_CHANGE or SLOT_DEACTIVATED when the workshop closed it (DI-190); null otherwise")
    val closeReason: WithdrawalCloseReason?,
)

/** The student's requests, newest first, and whether the screen may offer a new one (RF-20). */
data class MyWithdrawalRequestsResponse(
    @field:Schema(description = "True when the student is active, monthly and has a fixed slot")
    val canRequest: Boolean,
    val items: List<WithdrawalRequestResponse>,
)

fun MyWithdrawalRequests.toResponse() = MyWithdrawalRequestsResponse(canRequest, items.map { it.toResponse() })

fun WithdrawalRequest.toResponse() = WithdrawalRequestResponse(
    id = id, status = status, reason = reason, createdAt = createdAt, resolvedAt = resolvedAt, closeReason = closeReason,
)

fun WithdrawalRequestRow.toResponse() = WithdrawalRequestResponse(
    id = id, status = status, reason = reason, createdAt = createdAt, resolvedAt = resolvedAt, closeReason = closeReason,
)
