package ar.melocoton.assistant.infrastructure.persistence

import ar.melocoton.assistant.domain.AiCallResult
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.math.BigDecimal
import java.time.Instant

interface AiCallJpaRepository : JpaRepository<AiCallEntity, Long> {

    @Query(
        """SELECT c FROM AiCallEntity c
           WHERE c.studentId = :studentId AND c.createdAt >= :from AND c.createdAt < :to
             AND (c.result IN (:counting) OR c.model IS NOT NULL)
           ORDER BY c.id""",
    )
    fun findCounting(
        @Param("studentId") studentId: Long,
        @Param("from") from: Instant,
        @Param("to") to: Instant,
        @Param("counting") counting: Collection<AiCallResult>,
    ): List<AiCallEntity>

    // `model IS NOT NULL` matches the partial index (V13); a row without model never reached the provider and costs 0.
    @Query(
        """SELECT COALESCE(SUM(c.costUsd), 0) FROM AiCallEntity c
           WHERE c.createdAt >= :from AND c.createdAt < :to AND c.model IS NOT NULL""",
    )
    fun sumCost(@Param("from") from: Instant, @Param("to") to: Instant): BigDecimal

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        """UPDATE AiCallEntity c
           SET c.model = :model, c.inputTokens = :inputTokens, c.outputTokens = :outputTokens, c.costUsd = :costUsd,
               c.latencyMs = :latencyMs, c.result = :result, c.retries = :retries
           WHERE c.id = :id AND c.result = :inProgress""",
    )
    @Suppress("LongParameterList")
    fun finish(
        @Param("id") id: Long,
        @Param("model") model: String?,
        @Param("inputTokens") inputTokens: Int,
        @Param("outputTokens") outputTokens: Int,
        @Param("costUsd") costUsd: BigDecimal,
        @Param("latencyMs") latencyMs: Int,
        @Param("result") result: AiCallResult,
        @Param("retries") retries: Short,
        @Param("inProgress") inProgress: AiCallResult,
    ): Int

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE AiCallEntity c SET c.result = :degraded WHERE c.result = :inProgress AND c.createdAt < :createdBefore")
    fun closeInterrupted(
        @Param("createdBefore") createdBefore: Instant,
        @Param("degraded") degraded: AiCallResult,
        @Param("inProgress") inProgress: AiCallResult,
    ): Int
}
