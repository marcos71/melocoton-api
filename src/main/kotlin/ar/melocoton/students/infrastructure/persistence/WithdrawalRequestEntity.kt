package ar.melocoton.students.infrastructure.persistence

import ar.melocoton.students.domain.WithdrawalCloseReason
import ar.melocoton.students.domain.WithdrawalRequestStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** Row of `withdrawal_request` (V1, V10). Only this adapter knows JPA (DI-04). */
@Entity
@Table(name = "withdrawal_request")
class WithdrawalRequestEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "student_id")
    val studentId: Long,

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "text")
    var status: WithdrawalRequestStatus,

    @Column(name = "created_by")
    val createdBy: Long,

    @Column(name = "created_at")
    val createdAt: Instant,

    val reason: String?,

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", columnDefinition = "text")
    var closeReason: WithdrawalCloseReason?,

    @Column(name = "resolved_by")
    var resolvedBy: Long?,

    @Column(name = "resolved_at")
    var resolvedAt: Instant?,
)
