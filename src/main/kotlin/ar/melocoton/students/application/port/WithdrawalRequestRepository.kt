package ar.melocoton.students.application.port

import ar.melocoton.students.domain.WithdrawalRequest
import java.time.Instant

/** Output port for withdrawal requests (RF-20). */
interface WithdrawalRequestRepository {

    /**
     * Stores a pending request and writes it right away.
     * @throws ar.melocoton.students.domain.WithdrawalAlreadyRequested the student already has a pending request (RN-07)
     */
    fun create(studentId: Long, reason: String?, createdBy: Long, createdAt: Instant): WithdrawalRequest

    /** The request, without locking it. */
    fun findById(requestId: Long): WithdrawalRequest?

    /** The request, locked for update. */
    fun lockById(requestId: Long): WithdrawalRequest?

    /** The student's pending request, locked for update. */
    fun lockPendingByStudent(studentId: Long): WithdrawalRequest?

    /** Writes the state of a request already loaded in this transaction. */
    fun save(request: WithdrawalRequest)
}
