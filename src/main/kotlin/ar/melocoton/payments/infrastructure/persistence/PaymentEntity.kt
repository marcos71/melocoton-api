package ar.melocoton.payments.infrastructure.persistence

import ar.melocoton.payments.domain.NewPayment
import ar.melocoton.payments.domain.Payment
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.Immutable
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** Row of `payment` (V1): insert-only (RN-06), so Hibernate never issues an UPDATE for it. */
@Entity
@Immutable
@Table(name = "payment")
class PaymentEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "student_id")
    val studentId: Long,

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "text")
    val concept: PaymentConcept,

    /** A month is stored as its first day (V1 has a CHECK for it). */
    @Column
    val period: LocalDate?,

    @Column(name = "booking_id")
    val bookingId: Long?,

    @Column
    val amount: Int,

    @Column(name = "paid_on")
    val paidOn: LocalDate,

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "text")
    val method: PaymentMethod,

    @Column(name = "recorded_by")
    val recordedBy: Long,

    @Column(name = "recorded_at")
    val recordedAt: Instant,
)

fun PaymentEntity.toDomain() = Payment(
    id = requireNotNull(id),
    studentId = studentId,
    concept = concept,
    period = period?.let(YearMonth::from),
    bookingId = bookingId,
    amount = amount,
    paidOn = paidOn,
    method = method,
    recordedBy = recordedBy,
    recordedAt = recordedAt,
)

fun NewPayment.toEntity(recordedBy: Long, recordedAt: Instant) = PaymentEntity(
    studentId = studentId,
    concept = concept,
    period = period?.atDay(1),
    bookingId = bookingId,
    amount = amount,
    paidOn = paidOn,
    method = method,
    recordedBy = recordedBy,
    recordedAt = recordedAt,
)
