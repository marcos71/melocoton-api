package ar.melocoton.assistant.infrastructure.persistence

import ar.melocoton.assistant.application.port.AiCallRepository
import ar.melocoton.assistant.domain.AiCall
import ar.melocoton.assistant.domain.AiCallResult
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.time.Instant

@Repository
class AiCallRepositoryJpa(private val jpa: AiCallJpaRepository) : AiCallRepository {

    override fun insert(studentId: Long, createdAt: Instant, model: String?, result: AiCallResult): Long {
        val saved = jpa.saveAndFlush(AiCallEntity(studentId = studentId, createdAt = createdAt, model = model, result = result))
        return checkNotNull(saved.id) { "A stored ai_call always has an id" }
    }

    override fun findCountingInMonth(studentId: Long, from: Instant, to: Instant): List<AiCall> =
        jpa.findCounting(studentId, from, to, COUNTING_RESULTS).map { it.toDomain() }

    override fun spendUsd(from: Instant, to: Instant): BigDecimal = jpa.sumCost(from, to)

    override fun finish(
        id: Long,
        model: String?,
        inputTokens: Int,
        outputTokens: Int,
        costUsd: BigDecimal,
        latencyMs: Int,
        result: AiCallResult,
        retries: Int,
    ): Boolean = jpa.finish(
        id, model, inputTokens, outputTokens, costUsd, latencyMs, result, retries.toShort(), AiCallResult.IN_PROGRESS,
    ) == 1

    override fun closeInterrupted(createdBefore: Instant): Int =
        jpa.closeInterrupted(createdBefore, AiCallResult.DEGRADED_PROVIDER, AiCallResult.IN_PROGRESS)

    private companion object {
        /** A row without a model counts only as a useful query, so only these two results matter then. */
        val COUNTING_RESULTS = setOf(AiCallResult.IN_PROGRESS, AiCallResult.OK)
    }
}
