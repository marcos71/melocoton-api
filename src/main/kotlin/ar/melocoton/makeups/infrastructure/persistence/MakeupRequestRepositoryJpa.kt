package ar.melocoton.makeups.infrastructure.persistence

import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequest
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.makeups.domain.OpenRequestExists
import ar.melocoton.shared.infrastructure.persistence.violatesUniqueIndex
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate

/**
 * Adapter of [MakeupRequestRepository]. Writes go through the JPA entity and flush; reads and locks are
 * plain SQL joined with `slot`, because the domain request carries the start of its lessons. The row is
 * only written through the entity, so the persistence context is never stale.
 */
@Repository
class MakeupRequestRepositoryJpa(
    private val jpa: MakeupRequestJpaRepository,
    private val jdbc: JdbcTemplate,
) : MakeupRequestRepository {

    override fun create(
        studentId: Long,
        originalBookingId: Long,
        targetSlotId: Long,
        targetDate: LocalDate,
        createdBy: Long,
        createdAt: Instant,
    ): MakeupRequest {
        val entity = MakeupRequestEntity(
            studentId = studentId,
            status = MakeupRequestStatus.PENDING,
            createdBy = createdBy,
            createdAt = createdAt,
            reason = null,
            closeReason = null,
            resolvedBy = null,
            resolvedAt = null,
            originalBookingId = originalBookingId,
            targetSlotId = targetSlotId,
            targetDate = targetDate,
            proposedSlotId = null,
            proposedDate = null,
            expiresAt = null,
            makeupBookingId = null,
        )
        val id = try {
            checkNotNull(jpa.saveAndFlush(entity).id) { "A stored request always has an id" }
        } catch (e: DataIntegrityViolationException) {
            // The use case checks first; the partial unique index is the last barrier (RN-07).
            if (e.violatesUniqueIndex(ONE_OPEN_PER_STUDENT_INDEX)) throw OpenRequestExists()
            throw e
        }
        return checkNotNull(findById(id)) { "Request $id disappeared" }
    }

    override fun findById(requestId: Long): MakeupRequest? = find("r.id = ?", requestId)

    override fun lockById(requestId: Long): MakeupRequest? = find("r.id = ?", requestId, lock = true)

    override fun lockOpenByStudent(studentId: Long): MakeupRequest? =
        find(
            "r.student_id = ? AND r.status IN (?, ?)",
            studentId, MakeupRequestStatus.PENDING.name, MakeupRequestStatus.COUNTER_PROPOSED.name,
            lock = true,
        )

    override fun findOpenByStudent(studentId: Long): MakeupRequest? =
        find("r.student_id = ? AND r.status IN (?, ?)", studentId, MakeupRequestStatus.PENDING.name, MakeupRequestStatus.COUNTER_PROPOSED.name)

    override fun findStudentIdsWithPendingRequestUpTo(today: LocalDate): Set<Long> = jdbc.query(
        "SELECT student_id FROM makeup_request WHERE status = ? AND target_date <= ?",
        { rs, _ -> rs.getLong("student_id") },
        MakeupRequestStatus.PENDING.name, today,
    ).toSet()

    override fun findStudentIdsWithCounterProposalExpiredBy(at: Instant): Set<Long> = jdbc.query(
        "SELECT student_id FROM makeup_request WHERE status = ? AND expires_at <= ?",
        { rs, _ -> rs.getLong("student_id") },
        MakeupRequestStatus.COUNTER_PROPOSED.name, Timestamp.from(at),
    ).toSet()

    override fun findOpenStudentIdsTargeting(slotId: Long): Set<Long> = jdbc.query(
        """SELECT student_id FROM makeup_request
           WHERE (status = ? AND target_slot_id = ?) OR (status = ? AND proposed_slot_id = ?)""",
        { rs, _ -> rs.getLong("student_id") },
        MakeupRequestStatus.PENDING.name, slotId, MakeupRequestStatus.COUNTER_PROPOSED.name, slotId,
    ).toSet()

    override fun findOpenStudentIdsTargetingLesson(slotId: Long, lessonDate: LocalDate): Set<Long> = jdbc.query(
        """SELECT student_id FROM makeup_request
           WHERE (status = ? AND target_slot_id = ? AND target_date = ?)
              OR (status = ? AND proposed_slot_id = ? AND proposed_date = ?)""",
        { rs, _ -> rs.getLong("student_id") },
        MakeupRequestStatus.PENDING.name, slotId, lessonDate, MakeupRequestStatus.COUNTER_PROPOSED.name, slotId, lessonDate,
    ).toSet()

    override fun lockByMakeupBookingId(bookingId: Long): MakeupRequest? =
        find("r.makeup_booking_id = ?", bookingId, lock = true)

    override fun save(request: MakeupRequest) {
        val entity = checkNotNull(jpa.findByIdOrNull(request.id)) { "Request ${request.id} disappeared" }
        entity.status = request.status
        entity.closeReason = request.closeReason
        entity.reason = request.reason
        entity.resolvedBy = request.resolvedBy
        entity.resolvedAt = request.resolvedAt
        entity.proposedSlotId = request.proposedSlotId
        entity.proposedDate = request.proposedDate
        entity.expiresAt = request.expiresAt?.toInstant()
        entity.makeupBookingId = request.makeupBookingId
        jpa.flush()
    }

    private fun find(condition: String, vararg args: Any, lock: Boolean = false): MakeupRequest? =
        jdbc.query(
            "SELECT $REQUEST_COLUMNS FROM $REQUEST_JOINS WHERE $condition" + if (lock) " FOR UPDATE OF r" else "",
            { rs, _ -> rs.toMakeupRequest() },
            *args,
        ).singleOrNull()

    private companion object {
        const val ONE_OPEN_PER_STUDENT_INDEX = "makeup_request_one_open_per_student_uq"
    }
}
