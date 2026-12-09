package ar.melocoton.bookings.application

import ar.melocoton.payments.application.port.PaymentQueries
import java.time.LocalDate

/**
 * A student with unpaid months from a closed monthly span gets no fixed slot and no drop-in booking until they are
 * paid (DI-110, DI-175). Call it holding the student lock; the student exists, so it has a payer.
 *
 * @throws ar.melocoton.payments.domain.DebtFromClosedSpans some month of a closed span is unpaid
 */
internal fun requireNoDebtFromClosedSpans(payments: PaymentQueries, studentId: Long, paymentDueDay: Int, today: LocalDate) {
    val payer = checkNotNull(payments.findPayer(studentId)) { "Student $studentId has no payer" }
    payer.account.requireNoDebtFromClosedSpans(paymentDueDay, today)
}
