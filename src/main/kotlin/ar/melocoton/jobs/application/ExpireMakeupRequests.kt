package ar.melocoton.jobs.application

import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime

/**
 * Persists the expiry of the open make-up requests (RN-19, RN-21, RF-48): a counter-proposal past its TTL or the
 * proposed lesson start, and a pending request that reached the start of its target lesson. The domain decides
 * which are due ([ar.melocoton.makeups.domain.MakeupRequest.expireIfDue]); the entitlement is not consumed.
 *
 * Idempotent: a second run finds nothing due. Not `@Transactional`: each student is its own transaction, so a
 * failure (a lock timeout, say) does not undo the others; the run goes on and fails at the end, and the next run
 * retries it. Inside each transaction the lock order is the global one, student then their open request, the same as
 * every use case that touches a request and as [ExpireAbsences]. The plain read only narrows whom to lock (a coarse
 * filter, never stricter than the rule); the request is re-read under the lock, its stored status checked again and
 * the domain decides.
 */
@Service
class ExpireMakeupRequests(
    private val students: StudentRepository,
    private val requests: MakeupRequestRepository,
    private val transactions: TransactionRunner,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** @throws Exception the first failure, with the later ones suppressed, after every student was tried */
    fun expireCounterProposals(): JobResult {
        val ranAt = clock.instant()
        val candidates = requests.findStudentIdsWithCounterProposalExpiredBy(ranAt)
        return expire("expire-counter-proposals", candidates, MakeupRequestStatus.COUNTER_PROPOSED, ranAt)
    }

    /** @throws Exception the first failure, with the later ones suppressed, after every student was tried */
    fun expirePendingRequests(): JobResult {
        val ranAt = clock.instant()
        val candidates = requests.findStudentIdsWithPendingRequestUpTo(workshopTime(ranAt).toLocalDate())
        return expire("expire-pending-requests", candidates, MakeupRequestStatus.PENDING, ranAt)
    }

    private fun expire(job: String, candidates: Set<Long>, stored: MakeupRequestStatus, ranAt: Instant): JobResult {
        val now = workshopTime(ranAt)
        val affected = transactions.forEachStudent(job, candidates.sorted(), log) {
            if (expireStudent(it, stored, now, ranAt)) 1 else 0
        }
        return JobResult(affected, ranAt)
    }

    private fun workshopTime(at: Instant): LocalDateTime = LocalDateTime.ofInstant(at, WorkshopTime.ZONE)

    private fun expireStudent(studentId: Long, stored: MakeupRequestStatus, now: LocalDateTime, ranAt: Instant): Boolean {
        students.lockById(studentId) ?: return false
        val request = requests.lockOpenByStudent(studentId)?.takeIf { it.status == stored } ?: return false
        if (!request.expireIfDue(now, ranAt)) return false
        requests.save(request)
        return true
    }
}
