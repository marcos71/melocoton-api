package ar.melocoton.assistant.application.port

import ar.melocoton.assistant.domain.Idea
import ar.melocoton.assistant.domain.IdeaPrompt
import java.math.BigDecimal

/**
 * Output port to the AI model (02, 1.1). The adapter applies the timeout, the retry, the circuit breaker and the
 * queue, and never throws: any failure comes back as [AiProviderOutcome.Failed] so the use case can serve the seed ideas.
 */
interface AiProvider {

    /** The model that answers; null when the assistant is disabled. */
    val model: String?

    fun requestIdeas(prompt: IdeaPrompt): AiProviderOutcome
}

/** What the query consumed, to record in `ai_call` (RF-69). [model] is null when no attempt reached the provider. */
data class AiUsage(
    val model: String?,
    val inputTokens: Int,
    val outputTokens: Int,
    val costUsd: BigDecimal,
    val retries: Int,
    val latencyMs: Int,
)

sealed interface AiProviderOutcome {
    val usage: AiUsage

    /** The model answered and the ideas passed the validation of RNF-24. */
    data class Answered(val ideas: List<Idea>, override val usage: AiUsage) : AiProviderOutcome

    data class Failed(override val usage: AiUsage) : AiProviderOutcome
}
