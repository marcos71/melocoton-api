package ar.melocoton.assistant.domain

import java.time.LocalDate

/** Where the ideas of an answer come from. */
enum class IdeaSource { AI, SEED }

/** Why the student got seed ideas instead of the model's (CU-IA1 4a to 4c). */
enum class DegradationReason { PROVIDER_UNAVAILABLE, MONTHLY_BUDGET_EXHAUSTED }

/** The answer to a query (CU-IA1). [degradationReason] is set exactly when [source] is [IdeaSource.SEED]. */
data class IdeasResult(
    val callId: Long,
    val source: IdeaSource,
    val degradationReason: DegradationReason?,
    val ideas: List<Idea>,
    val remainingQueriesThisMonth: Int,
)

/** How much of the month the student used and whether the assistant can answer now (RF-68, DI-257 P3). */
data class AssistantUsage(val used: Int, val limit: Int, val renewsOn: LocalDate, val assistantAvailable: Boolean)
