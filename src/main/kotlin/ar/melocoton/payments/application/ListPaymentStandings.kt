package ar.melocoton.payments.application

import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.MonthlyStanding
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

data class StudentStanding(val studentId: Long, val name: String, val standing: MonthlyStanding)

/**
 * CU-17 2b: the Al día / Adeuda standing of the active students, by name (DI-120). A monthly student is always
 * listed; a drop-in student only while it owes months from a past monthly span (DI-174). An inactive student is not listed (DI-122).
 */
@Service
@Transactional(readOnly = true)
class ListPaymentStandings(
    private val queries: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    fun list(standing: PaymentStanding?, studentId: Long?): List<StudentStanding> {
        val paymentDueDay = settings.get().paymentDueDay
        val today = WorkshopTime.now(clock).toLocalDate()
        return queries.findActivePayers(studentId?.let { listOf(it) })
            .mapNotNull { payer -> payer.listedStanding(paymentDueDay, today)?.let { StudentStanding(payer.studentId, payer.name, it) } }
            .filter { standing == null || it.standing.standing == standing }
    }
}
