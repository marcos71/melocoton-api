package ar.melocoton.assistant.infrastructure.ai

import ar.melocoton.assistant.domain.ProposedIdea

/** One attempt against a model. Timeout, retry and circuit breaker are not its business: [GuardedAiProvider] applies them. */
interface AiModelClient {

    /** The model name; null when the assistant is disabled. */
    val model: String?

    /** @throws AiAttemptFailed the attempt failed */
    fun generate(prompt: RenderedPrompt): ModelReply
}

/** What the model answered, not yet validated. An empty [ideas] means there was no usable answer. */
data class ModelReply(val ideas: List<ProposedIdea>, val inputTokens: Int, val outputTokens: Int)

/** A failed attempt. [retryable] is true for transient failures; the tokens are what the provider reported, if any. */
class AiAttemptFailed(
    val retryable: Boolean,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    message: String,
) : RuntimeException(message)
