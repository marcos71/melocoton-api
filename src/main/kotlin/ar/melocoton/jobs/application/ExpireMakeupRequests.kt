package ar.melocoton.jobs.application

import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime

/**
 * Persists the expiry of the open make-up requests (RN-19, RN-21, RF-48): a counter-proposal past its TTL or the
 * proposed lesson start, and a pending request that reached the start of its target lesson. The domain decides
 * which are due ([ar.melocoton.makeups.domain.MakeupRequest.expireIfDue]); the entitlement is not consumed.
 *
 * Idempotent: a second run finds nothing due. Lock order: each student in ascending id, then their open request.
 * This is the global order student -> request, the same as every use case that touches a request and as
 * [ExpireAbsences]. The request is re-read under the lock and its stored status checked again, because it may have
 * changed since the plain read.
 */
@Service
class ExpireMakeupRequests(
    private val students: StudentRepository,
    private val requests: MakeupRequestRepository,
    private val clock: Clock,
) {

    @Transactional
    fun expireCounterProposals(): JobResult = expire(MakeupRequestStatus.COUNTER_PROPOSED)

    @Transactional
    fun expirePendingRequests(): JobResult = expire(MakeupRequestStatus.PENDING)

    private fun expire(stored: MakeupRequestStatus): JobResult {
        val ranAt = clock.instant()
        val now = LocalDateTime.ofInstant(ranAt, WorkshopTime.ZONE)
        val affected = requests.findStudentIdsWithStatus(stored).sorted().count { expireStudent(it, stored, now, ranAt) }
        return JobResult(affected, ranAt)
    }

    private fun expireStudent(studentId: Long, stored: MakeupRequestStatus, now: LocalDateTime, ranAt: Instant): Boolean {
        students.lockById(studentId) ?: return false
        val request = requests.lockOpenByStudent(studentId)?.takeIf { it.status == stored } ?: return false
        if (!request.expireIfDue(now, ranAt)) return false
        requests.save(request)
        return true
    }
}
