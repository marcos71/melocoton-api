package ar.melocoton.assistant.infrastructure.persistence

import ar.melocoton.assistant.domain.AiCall
import ar.melocoton.assistant.domain.AiCallResult
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant

/** Row of `ai_call` (V1). Rows are inserted here and finished with conditional updates, never with a dirty-checked entity. */
@Entity
@Table(name = "ai_call")
class AiCallEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "student_id")
    val studentId: Long,

    @Column(name = "created_at")
    val createdAt: Instant,

    @Column
    val model: String?,

    @Column(name = "input_tokens")
    val inputTokens: Int = 0,

    @Column(name = "output_tokens")
    val outputTokens: Int = 0,

    @Column(name = "cost_usd", precision = 10, scale = 6)
    val costUsd: BigDecimal = BigDecimal.ZERO,

    @Column(name = "latency_ms")
    val latencyMs: Int? = null,

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "text")
    val result: AiCallResult,

    /** `smallint` in the database. */
    @Column
    val retries: Short = 0,
)

fun AiCallEntity.toDomain() = AiCall(
    id = requireNotNull(id),
    studentId = studentId,
    createdAt = createdAt,
    model = model,
    inputTokens = inputTokens,
    outputTokens = outputTokens,
    costUsd = costUsd,
    latencyMs = latencyMs,
    result = result,
    retries = retries.toInt(),
)
