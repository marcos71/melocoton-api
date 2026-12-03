package ar.melocoton.makeups.infrastructure.persistence

import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.makeups.domain.RequestCloseReason
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.time.LocalDate

/** Row of `makeup_request` (V1, V9). Only this adapter knows JPA (DI-04). */
@Entity
@Table(name = "makeup_request")
class MakeupRequestEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "student_id")
    val studentId: Long,

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "text")
    var status: MakeupRequestStatus,

    @Column(name = "created_by")
    val createdBy: Long,

    @Column(name = "created_at")
    val createdAt: Instant,

    var reason: String?,

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason", columnDefinition = "text")
    var closeReason: RequestCloseReason?,

    @Column(name = "resolved_by")
    var resolvedBy: Long?,

    @Column(name = "resolved_at")
    var resolvedAt: Instant?,

    @Column(name = "original_booking_id")
    val originalBookingId: Long,

    @Column(name = "target_slot_id")
    val targetSlotId: Long,

    @Column(name = "target_date")
    val targetDate: LocalDate,

    @Column(name = "proposed_slot_id")
    var proposedSlotId: Long?,

    @Column(name = "proposed_date")
    var proposedDate: LocalDate?,

    @Column(name = "expires_at")
    var expiresAt: Instant?,

    @Column(name = "makeup_booking_id")
    var makeupBookingId: Long?,
)
