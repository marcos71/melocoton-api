package ar.melocoton.payments.application.port

import ar.melocoton.payments.domain.NewPayment
import ar.melocoton.payments.domain.Payment
import ar.melocoton.payments.domain.PaymentConcept
import java.time.Instant
import java.time.YearMonth

/** Output port for the write side of payments (CU-16). Payments are insert-only (RN-06). */
interface PaymentRepository {

    /** Stores the payment and writes it right away. */
    fun create(payment: NewPayment, recordedBy: Long, recordedAt: Instant): Payment

    /**
     * The latest payment of the student with the same concept and period (MONTHLY_FEE) or booking
     * (DROP_IN_CLASS), or null when there is none (CU-16 3a).
     */
    fun findLatestDuplicate(studentId: Long, concept: PaymentConcept, period: YearMonth?, bookingId: Long?): Payment?
}
