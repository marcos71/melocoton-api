package ar.melocoton.students.application

import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.WithdrawalRequestDetail
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import ar.melocoton.students.domain.WithdrawalRequestNotFound
import ar.melocoton.students.domain.WithdrawalRequestStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A withdrawal request with its student's contact data, and the impact of applying it while it is pending. */
data class WithdrawalRequestView(val detail: WithdrawalRequestDetail, val impact: WithdrawalImpact?)

/** CU-11 variant a, CU-05 2c: the lead teacher opens a withdrawal request before applying it. */
@Service
class GetWithdrawalRequest(
    students: StudentQueries,
    payments: PaymentQueries,
    settings: SettingsRepository,
    makeupRequests: MakeupRequestRepository,
    private val withdrawalRequests: WithdrawalRequestQueries,
    private val clock: Clock,
) {
    private val reading = WithdrawalImpactReading(students, payments, settings, makeupRequests, withdrawalRequests)

    @Transactional(readOnly = true)
    fun get(requestId: Long): WithdrawalRequestView {
        val detail = withdrawalRequests.findDetail(requestId) ?: throw WithdrawalRequestNotFound()
        val impact = detail.request.takeIf { it.status == WithdrawalRequestStatus.PENDING }
            ?.let { reading.read(it.studentId, WorkshopTime.now(clock)) }
        return WithdrawalRequestView(detail, impact)
    }
}
