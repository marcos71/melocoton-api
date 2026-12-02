package ar.melocoton.payments.infrastructure.persistence

import ar.melocoton.payments.domain.PaymentConcept
import org.springframework.data.jpa.repository.JpaRepository
import java.time.LocalDate

interface PaymentJpaRepository : JpaRepository<PaymentEntity, Long> {

    fun findFirstByStudentIdAndConceptAndPeriodOrderByIdDesc(
        studentId: Long,
        concept: PaymentConcept,
        period: LocalDate,
    ): PaymentEntity?

    fun findFirstByStudentIdAndConceptAndBookingIdOrderByIdDesc(
        studentId: Long,
        concept: PaymentConcept,
        bookingId: Long,
    ): PaymentEntity?
}
