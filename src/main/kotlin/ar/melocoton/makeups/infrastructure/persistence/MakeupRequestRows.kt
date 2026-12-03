package ar.melocoton.makeups.infrastructure.persistence

import ar.melocoton.makeups.domain.MakeupRequest
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.makeups.domain.RequestCloseReason
import ar.melocoton.shared.domain.WorkshopTime
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime

/**
 * The domain request carries the start of its lessons, which only `slot` knows, so every read joins it. The
 * repository and the screen queries share this select and its mapping.
 */
internal const val REQUEST_COLUMNS =
    """r.id, r.student_id, r.status, r.close_reason, r.reason, r.created_by, r.created_at, r.resolved_by, r.resolved_at,
       r.original_booking_id, r.target_slot_id, r.target_date, r.proposed_slot_id, r.proposed_date, r.expires_at,
       r.makeup_booking_id, ts.start_time AS target_start_time, ps.start_time AS proposed_start_time"""

internal const val REQUEST_JOINS =
    """makeup_request r
       JOIN slot ts ON ts.id = r.target_slot_id
       LEFT JOIN slot ps ON ps.id = r.proposed_slot_id"""

internal fun ResultSet.toMakeupRequest(): MakeupRequest {
    val proposedDate = getObject("proposed_date", LocalDate::class.java)
    val proposedStartTime = getObject("proposed_start_time", LocalTime::class.java)
    return MakeupRequest(
        id = getLong("id"),
        studentId = getLong("student_id"),
        originalBookingId = getLong("original_booking_id"),
        targetSlotId = getLong("target_slot_id"),
        targetDate = getObject("target_date", LocalDate::class.java),
        targetStartsAt = LocalDateTime.of(
            getObject("target_date", LocalDate::class.java),
            getObject("target_start_time", LocalTime::class.java),
        ),
        status = MakeupRequestStatus.valueOf(getString("status")),
        closeReason = getString("close_reason")?.let(RequestCloseReason::valueOf),
        reason = getString("reason"),
        createdBy = getLong("created_by"),
        createdAt = getInstant("created_at"),
        resolvedBy = getNullableLong("resolved_by"),
        resolvedAt = getNullableInstant("resolved_at"),
        proposedSlotId = getNullableLong("proposed_slot_id"),
        proposedDate = proposedDate,
        proposedStartsAt = if (proposedDate != null && proposedStartTime != null) {
            LocalDateTime.of(proposedDate, proposedStartTime)
        } else {
            null
        },
        expiresAt = getNullableInstant("expires_at")?.toWorkshopTime(),
        makeupBookingId = getNullableLong("makeup_booking_id"),
    )
}

private fun ResultSet.getNullableLong(column: String): Long? = getLong(column).takeUnless { wasNull() }

private fun ResultSet.getNullableInstant(column: String): Instant? =
    getObject(column, OffsetDateTime::class.java)?.toInstant()

private fun ResultSet.getInstant(column: String): Instant =
    checkNotNull(getNullableInstant(column)) { "$column is never null" }

internal fun Instant.toWorkshopTime(): LocalDateTime = LocalDateTime.ofInstant(this, WorkshopTime.ZONE)

internal fun LocalDateTime.toInstant(): Instant = atZone(WorkshopTime.ZONE).toInstant()
