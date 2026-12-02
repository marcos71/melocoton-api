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
 * CU-17 2b: the Al día / Adeuda standing of the monthly students, by name (DI-120). A drop-in or an inactive
 * student has no standing, so it is not listed (DI-121, DI-122).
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
        return queries.findMonthlyPayers(studentId?.let { listOf(it) })
            .mapNotNull { payer -> payer.standing(paymentDueDay, today)?.let { StudentStanding(payer.studentId, payer.name, it) } }
            .filter { standing == null || it.standing.standing == standing }
    }
}
