package ar.melocoton.jobs.application

import ar.melocoton.assistant.application.port.AiCallRepository
import ar.melocoton.assistant.domain.AiCall
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Persists the interruption of the assistant queries (RN-21, RF-68): an `IN_PROGRESS` row older than
 * [AiCall.STALE_AFTER] means the API stopped before it could finish the query, so it becomes `DEGRADED_PROVIDER`,
 * the same value the reads already show for it. Idempotent: a second run finds nothing to close.
 */
@Service
class CloseInterruptedAiCalls(
    private val calls: AiCallRepository,
    private val clock: Clock,
) {

    @Transactional
    fun close(): JobResult {
        val ranAt = clock.instant()
        return JobResult(calls.closeInterrupted(ranAt.minus(AiCall.STALE_AFTER)), ranAt)
    }
}
