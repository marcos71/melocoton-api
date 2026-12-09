package ar.melocoton.students.domain

import java.time.Instant

const val MAX_WITHDRAWAL_REASON_LENGTH = 500

enum class WithdrawalRequestStatus { PENDING, APPLIED, CANCELLED }

/** Why a withdrawal request was closed without being applied; the stored names are shared with the other requests. */
enum class WithdrawalCloseReason { CANCELLATION, ENROLLMENT_CHANGE, SLOT_DEACTIVATED }

/** A monthly student's request to leave the workshop, which the lead teacher applies (RN-07, RF-20, RF-21). */
class WithdrawalRequest(
    val id: Long,
    val studentId: Long,
    status: WithdrawalRequestStatus,
    val reason: String?,
    val createdBy: Long,
    val createdAt: Instant,
    closeReason: WithdrawalCloseReason?,
    resolvedBy: Long?,
    resolvedAt: Instant?,
) {
    var status = status
        private set
    var closeReason = closeReason
        private set
    var resolvedBy = resolvedBy
        private set
    var resolvedAt = resolvedAt
        private set

    /** @throws WithdrawalRequestStatusConflict the request is not pending */
    fun apply(by: Long, at: Instant) {
        close(WithdrawalRequestStatus.APPLIED, closeReason = null, by = by, at = at)
    }

    /** @throws WithdrawalRequestStatusConflict the request is not pending */
    fun cancel(by: Long, at: Instant) {
        close(WithdrawalRequestStatus.CANCELLED, WithdrawalCloseReason.CANCELLATION, by, at)
    }

    /**
     * DI-190: closes the request as cancelled when [student] can no longer ask for it (RF-20); [reason] is the workshop
     * event that took that away. The workshop closes it, so nobody resolves it. Returns whether it closed.
     *
     * @throws WithdrawalRequestStatusConflict the request is not pending
     */
    fun closeIfNoLongerRequestable(student: Student, reason: WithdrawalCloseReason, at: Instant): Boolean {
        require(reason in WORKSHOP_CLOSE_REASONS) { "$reason is not a workshop reason" }
        require(student.userId == studentId) { "The request belongs to student $studentId, not ${student.userId}" }
        if (status != WithdrawalRequestStatus.PENDING) throw WithdrawalRequestStatusConflict()
        if (student.canRequestWithdrawal()) return false
        close(WithdrawalRequestStatus.CANCELLED, reason, by = null, at = at)
        return true
    }

    /** @throws WithdrawalRequestNotFound the request is another student's: its id is not revealed */
    fun requireOwnedBy(studentId: Long) {
        if (this.studentId != studentId) throw WithdrawalRequestNotFound()
    }

    private companion object {
        val WORKSHOP_CLOSE_REASONS = setOf(WithdrawalCloseReason.ENROLLMENT_CHANGE, WithdrawalCloseReason.SLOT_DEACTIVATED)
    }

    private fun close(newStatus: WithdrawalRequestStatus, closeReason: WithdrawalCloseReason?, by: Long?, at: Instant) {
        if (status != WithdrawalRequestStatus.PENDING) throw WithdrawalRequestStatusConflict()
        status = newStatus
        this.closeReason = closeReason
        resolvedBy = by
        resolvedAt = at
    }
}

/**
 * The reason, trimmed; null when it is missing or blank (DI-177).
 *
 * @throws InvalidWithdrawalReason the reason is longer than [MAX_WITHDRAWAL_REASON_LENGTH]
 */
fun normalizedWithdrawalReason(reason: String?): String? {
    val trimmed = reason?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.length > MAX_WITHDRAWAL_REASON_LENGTH) throw InvalidWithdrawalReason()
    return trimmed
}
