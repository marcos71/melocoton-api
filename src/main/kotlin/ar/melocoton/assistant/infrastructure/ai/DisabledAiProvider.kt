package ar.melocoton.assistant.infrastructure.ai

/** Production without an AI key: the API starts and every query is served with the seed ideas. It does no I/O. */
class DisabledAiProvider : AiModelClient {

    override val model: String? = null

    override fun generate(prompt: RenderedPrompt): ModelReply =
        throw AiAttemptFailed(retryable = false, message = "The AI assistant is not configured")
}
