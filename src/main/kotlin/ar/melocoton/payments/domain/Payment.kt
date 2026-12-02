package ar.melocoton.payments.domain

import ar.melocoton.shared.domain.Role
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

enum class PaymentConcept { MONTHLY_FEE, DROP_IN_CLASS }

enum class PaymentMethod { CASH, TRANSFER }

/**
 * A recorded payment. It has no mutators: a payment is final and a mistake is fixed with a new
 * record, never by editing this one (RN-06).
 *
 * @param period the month paid, only for [PaymentConcept.MONTHLY_FEE].
 * @param bookingId the drop-in booking paid, only for [PaymentConcept.DROP_IN_CLASS].
 */
data class Payment(
    val id: Long,
    val studentId: Long,
    val concept: PaymentConcept,
    val period: YearMonth?,
    val bookingId: Long?,
    val amount: Int,
    val paidOn: LocalDate,
    val method: PaymentMethod,
    val recordedBy: Long,
    val recordedAt: Instant,
)

/** The single place that decides who sees payment data: only the lead teacher (D-29, DI-93). */
fun canSeePayments(role: Role): Boolean = role == Role.LEAD_TEACHER
