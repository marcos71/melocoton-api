package ar.melocoton.students.application

import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import ar.melocoton.students.application.port.WithdrawalRequestRow
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** The student's own withdrawal requests and whether they can ask for another one. */
data class MyWithdrawalRequests(val canRequest: Boolean, val items: List<WithdrawalRequestRow>)

/** CU-10, DI-176: the student's own withdrawal requests, newest first. */
@Service
class ListMyWithdrawalRequests(
    private val students: StudentRepository,
    private val queries: WithdrawalRequestQueries,
) {

    @Transactional(readOnly = true)
    fun list(studentId: Long): MyWithdrawalRequests {
        val student = students.findById(studentId) ?: throw StudentNotFound()
        return MyWithdrawalRequests(student.canRequestWithdrawal(), queries.findByStudent(studentId))
    }
}
