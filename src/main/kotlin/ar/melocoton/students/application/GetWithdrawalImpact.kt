package ar.melocoton.students.application

import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** CU-11 steps 2a to 2c: the lead teacher previews what withdrawing a student does, before confirming (RF-21). */
@Service
class GetWithdrawalImpact(
    students: StudentQueries,
    payments: PaymentQueries,
    settings: SettingsRepository,
    makeupRequests: MakeupRequestRepository,
    withdrawalRequests: WithdrawalRequestQueries,
    private val clock: Clock,
) {
    private val reading = WithdrawalImpactReading(students, payments, settings, makeupRequests, withdrawalRequests)

    @Transactional(readOnly = true)
    fun get(studentId: Long): WithdrawalImpact = reading.read(studentId, WorkshopTime.now(clock))
}
