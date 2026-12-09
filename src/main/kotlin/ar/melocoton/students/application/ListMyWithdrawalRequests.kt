package ar.melocoton.students.application

import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import ar.melocoton.students.application.port.WithdrawalRequestRow
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/**
 * The student's own withdrawal requests, whether they can ask for another one and, when the withdrawal is already
 * scheduled, the 1st of the month they leave (DI-187).
 */
data class MyWithdrawalRequests(
    val canRequest: Boolean,
    val items: List<WithdrawalRequestRow>,
    val withdrawalEffectiveDate: LocalDate? = null,
)

/** CU-10, DI-176: the student's own withdrawal requests, newest first. */
@Service
class ListMyWithdrawalRequests(
    private val students: StudentRepository,
    private val queries: WithdrawalRequestQueries,
) {

    @Transactional(readOnly = true)
    fun list(studentId: Long): MyWithdrawalRequests {
        val student = students.findById(studentId) ?: throw StudentNotFound()
        return MyWithdrawalRequests(
            canRequest = student.canRequestWithdrawal(),
            items = queries.findByStudent(studentId),
            withdrawalEffectiveDate = student.withdrawalEffectiveDate,
        )
    }
}
