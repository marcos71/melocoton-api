package ar.melocoton.payments.infrastructure.persistence

import ar.melocoton.payments.application.port.PaymentRepository
import ar.melocoton.payments.domain.NewPayment
import ar.melocoton.payments.domain.Payment
import ar.melocoton.payments.domain.PaymentConcept
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.YearMonth

@Repository
class PaymentRepositoryJpa(private val jpa: PaymentJpaRepository) : PaymentRepository {

    override fun create(payment: NewPayment, recordedBy: Long, recordedAt: Instant): Payment =
        jpa.saveAndFlush(payment.toEntity(recordedBy, recordedAt)).toDomain()

    override fun findLatestDuplicate(studentId: Long, concept: PaymentConcept, period: YearMonth?, bookingId: Long?): Payment? =
        when (concept) {
            PaymentConcept.MONTHLY_FEE ->
                period?.let { jpa.findFirstByStudentIdAndConceptAndPeriodOrderByIdDesc(studentId, concept, it.atDay(1)) }
            PaymentConcept.DROP_IN_CLASS ->
                bookingId?.let { jpa.findFirstByStudentIdAndConceptAndBookingIdOrderByIdDesc(studentId, concept, it) }
        }?.toDomain()
}
