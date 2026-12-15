package ar.melocoton.assistant.infrastructure.web

import ar.melocoton.assistant.domain.AssistantLimits
import ar.melocoton.assistant.domain.AssistantUsage
import ar.melocoton.assistant.domain.DegradationReason
import ar.melocoton.assistant.domain.Idea
import ar.melocoton.assistant.domain.IdeaQuery
import ar.melocoton.assistant.domain.IdeaSource
import ar.melocoton.assistant.domain.IdeasResult
import ar.melocoton.assistant.domain.Technique
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate

/**
 * Body of POST /api/v1/students/me/assistant/ideas (CU-IA1). The domain validates it, not Bean Validation, so a bad
 * value answers `invalid_query`.
 */
class IdeasRequest(
    @field:Schema(maxLength = IdeaQuery.TEXT_MAX_LENGTH, description = "What the student wants; blank or missing means no request")
    val query: String? = null,
    @field:Schema(
        minimum = "1",
        maximum = "${AssistantLimits.MAX_IDEA_COUNT}",
        defaultValue = "${AssistantLimits.DEFAULT_IDEA_COUNT}",
        description = "How many ideas to give",
    )
    val count: Int? = null,
)

data class IdeaResponse(val title: String, val description: String, val technique: Technique)

/** The ideas, from the model or from the seed list. [degradationReason] is present exactly when [source] is SEED. */
data class IdeasResponse(
    val callId: Long,
    val source: IdeaSource,
    val degradationReason: DegradationReason?,
    val ideas: List<IdeaResponse>,
    @field:Schema(description = "Queries the student can still make this month")
    val remainingQueriesThisMonth: Int,
)

data class AssistantUsageResponse(
    val used: Int,
    val limit: Int,
    @field:Schema(type = "string", format = "date", description = "First day of next month")
    val renewsOn: LocalDate,
    @field:Schema(description = "False when the model is not configured or the month's budget is spent")
    val assistantAvailable: Boolean,
)

data class SeedIdeasResponse(val ideas: List<IdeaResponse>)

fun Idea.toResponse() = IdeaResponse(title, description, technique)

fun IdeasResult.toResponse() = IdeasResponse(callId, source, degradationReason, ideas.map { it.toResponse() }, remainingQueriesThisMonth)

fun AssistantUsage.toResponse() = AssistantUsageResponse(used, limit, renewsOn, assistantAvailable)

fun List<Idea>.toSeedResponse() = SeedIdeasResponse(map { it.toResponse() })
