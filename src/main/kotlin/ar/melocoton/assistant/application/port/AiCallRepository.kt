package ar.melocoton.assistant.application.port

import ar.melocoton.assistant.domain.AiCall
import ar.melocoton.assistant.domain.AiCallResult
import java.math.BigDecimal
import java.time.Instant

/** Output port for `ai_call`, the usage log of the assistant (RF-68, RF-69). It never holds a query or an answer (RN-22). */
interface AiCallRepository {

    /** Inserts a row with zero tokens and cost, flushed so the next reads see it. Returns its id. */
    fun insert(studentId: Long, createdAt: Instant, model: String?, result: AiCallResult): Long

    /**
     * The student's rows in `[from, to)` that can count toward a quota: `IN_PROGRESS`, `OK` or any that called the
     * provider. Rejected rows can be many and never count, so they are left out.
     */
    fun findCountingInMonth(studentId: Long, from: Instant, to: Instant): List<AiCall>

    /** Cost of every student's provider calls in `[from, to)` (rows that never called it cost nothing); zero when there are none. */
    fun spendUsd(from: Instant, to: Instant): BigDecimal

    /** UPDATE ... WHERE id = :id AND result = 'IN_PROGRESS' (a row closed by the job is not overwritten). True when one row changed. */
    @Suppress("LongParameterList")
    fun finish(
        id: Long,
        model: String?,
        inputTokens: Int,
        outputTokens: Int,
        costUsd: BigDecimal,
        latencyMs: Int,
        result: AiCallResult,
        retries: Int,
    ): Boolean

    /** RN-21: sets `DEGRADED_PROVIDER` on the `IN_PROGRESS` rows created before [createdBefore]. Returns how many. */
    fun closeInterrupted(createdBefore: Instant): Int
}
