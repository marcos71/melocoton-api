package ar.melocoton.students.application

import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.WithdrawalAlreadyRequested
import ar.melocoton.students.domain.WithdrawalRequest
import ar.melocoton.students.domain.normalizedWithdrawalReason
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * CU-10, RF-20: a monthly student with a fixed slot asks the lead teacher for the withdrawal. One pending request
 * at a time (RN-07). The student is locked first, so a request cannot race the application of a previous one;
 * the partial unique index is the last barrier.
 */
@Service
class RequestWithdrawal(
    private val students: StudentRepository,
    private val requests: WithdrawalRequestRepository,
    private val clock: Clock,
) {
    @Transactional
    fun request(studentId: Long, reason: String?): WithdrawalRequest {
        val normalizedReason = normalizedWithdrawalReason(reason)
        val student = students.lockById(studentId) ?: throw StudentNotFound()
        student.requireCanRequestWithdrawal()
        if (requests.lockPendingByStudent(studentId) != null) throw WithdrawalAlreadyRequested()
        return requests.create(studentId, normalizedReason, createdBy = studentId, createdAt = clock.instant())
    }
}
