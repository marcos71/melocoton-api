package ar.melocoton.assistant.domain

import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

/** One row of `ai_call`: the usage of a query, never its text or its answer (RN-22). */
data class AiCall(
    val id: Long,
    val studentId: Long,
    val createdAt: Instant,
    /** Null when the provider was not called. */
    val model: String?,
    val inputTokens: Int,
    val outputTokens: Int,
    val costUsd: BigDecimal,
    val latencyMs: Int?,
    val result: AiCallResult,
    val retries: Int,
) {
    val calledProvider: Boolean get() = model != null

    /** RN-21: a query that has been in progress for too long was interrupted; it reads as a provider failure. */
    fun effectiveResult(now: Instant): AiCallResult =
        if (result == AiCallResult.IN_PROGRESS && createdAt.plus(STALE_AFTER) <= now) AiCallResult.DEGRADED_PROVIDER else result

    companion object {
        val STALE_AFTER: Duration = Duration.ofMinutes(2)
    }
}
