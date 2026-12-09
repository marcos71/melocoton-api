package ar.melocoton.students.application

import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.WithdrawalRequest
import ar.melocoton.students.domain.WithdrawalRequestNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * CU-10, RF-20: the student takes back a pending withdrawal request. Lock order: the student, then the request,
 * the same as applying it, so the two cannot both win. The request is first read without a lock only to check
 * the owner; its state is checked on the locked row.
 */
@Service
class CancelWithdrawalRequest(
    private val students: StudentRepository,
    private val requests: WithdrawalRequestRepository,
    private val clock: Clock,
) {
    @Transactional
    fun cancel(studentId: Long, requestId: Long): WithdrawalRequest {
        requests.findById(requestId)?.requireOwnedBy(studentId) ?: throw WithdrawalRequestNotFound()
        students.lockById(studentId) ?: throw StudentNotFound()
        val request = requests.lockById(requestId) ?: throw WithdrawalRequestNotFound()
        request.cancel(by = studentId, at = clock.instant())
        requests.save(request)
        return request
    }
}
