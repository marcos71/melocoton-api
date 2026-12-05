package ar.melocoton.students.infrastructure.persistence

import ar.melocoton.shared.infrastructure.persistence.violatesUniqueIndex
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.WithdrawalAlreadyRequested
import ar.melocoton.students.domain.WithdrawalRequest
import ar.melocoton.students.domain.WithdrawalRequestStatus
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.Instant

/**
 * Adapter of [WithdrawalRequestRepository]. Writes go through the JPA entity and flush; reads and locks are plain
 * SQL, so they always see the row as the lock wait left it, never a copy kept by the persistence context.
 */
@Repository
class WithdrawalRequestRepositoryJpa(
    private val jpa: WithdrawalRequestJpaRepository,
    private val jdbc: JdbcTemplate,
) : WithdrawalRequestRepository {

    override fun create(studentId: Long, reason: String?, createdBy: Long, createdAt: Instant): WithdrawalRequest {
        val entity = WithdrawalRequestEntity(
            studentId = studentId,
            status = WithdrawalRequestStatus.PENDING,
            createdBy = createdBy,
            createdAt = createdAt,
            reason = reason,
            closeReason = null,
            resolvedBy = null,
            resolvedAt = null,
        )
        val id = try {
            checkNotNull(jpa.saveAndFlush(entity).id) { "A stored request always has an id" }
        } catch (e: DataIntegrityViolationException) {
            // The use case checks first; the partial unique index is the last barrier (RN-07).
            if (e.violatesUniqueIndex(ONE_PENDING_PER_STUDENT_INDEX)) throw WithdrawalAlreadyRequested()
            throw e
        }
        return checkNotNull(findById(id)) { "Withdrawal request $id disappeared" }
    }

    override fun findById(requestId: Long): WithdrawalRequest? = find("r.id = ?", requestId)

    override fun lockById(requestId: Long): WithdrawalRequest? = find("r.id = ?", requestId, lock = true)

    override fun lockPendingByStudent(studentId: Long): WithdrawalRequest? =
        find("r.student_id = ? AND r.status = ?", studentId, WithdrawalRequestStatus.PENDING.name, lock = true)

    override fun save(request: WithdrawalRequest) {
        val entity = checkNotNull(jpa.findByIdOrNull(request.id)) { "Withdrawal request ${request.id} disappeared" }
        entity.status = request.status
        entity.closeReason = request.closeReason
        entity.resolvedBy = request.resolvedBy
        entity.resolvedAt = request.resolvedAt
        jpa.flush()
    }

    private fun find(condition: String, vararg args: Any, lock: Boolean = false): WithdrawalRequest? = jdbc.query(
        "SELECT $WITHDRAWAL_REQUEST_COLUMNS FROM withdrawal_request r WHERE $condition" + if (lock) " FOR UPDATE" else "",
        { rs, _ -> rs.toWithdrawalRequest() },
        *args,
    ).singleOrNull()

    private companion object {
        const val ONE_PENDING_PER_STUDENT_INDEX = "withdrawal_request_one_pending_per_student_uq"
    }
}
