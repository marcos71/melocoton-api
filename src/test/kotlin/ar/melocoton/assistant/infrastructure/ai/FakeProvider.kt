package ar.melocoton.assistant.infrastructure.ai

import ar.melocoton.assistant.domain.Idea
import ar.melocoton.assistant.domain.ProposedIdea
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/**
 * The model of the test profile: programmable, with no network. It is a singleton of the Spring test context
 * (as is the circuit breaker), so every test that uses it calls [reset] first.
 */
@Component
@Profile("test")
class FakeProvider : AiModelClient {

    private sealed interface Behaviour {
        data class Answer(val ideas: List<ProposedIdea>, val inputTokens: Int, val outputTokens: Int) : Behaviour
        data class Fail(val status: Int, val retryable: Boolean) : Behaviour
        data object Hang : Behaviour
    }

    @Volatile private var behaviour: Behaviour = Behaviour.Answer(emptyList(), 0, 0)

    @Volatile private var delay: Duration = Duration.ZERO

    private val callCount = AtomicInteger()

    @Volatile private var received: RenderedPrompt? = null

    val lastPrompt: RenderedPrompt? get() = received

    override val model: String = "fake-model"

    val calls: Int get() = callCount.get()

    fun answer(ideas: List<Idea>, inputTokens: Int = 100, outputTokens: Int = 50) = apply {
        behaviour = Behaviour.Answer(ideas.map { ProposedIdea(it.title, it.description, it.technique.name) }, inputTokens, outputTokens)
    }

    fun failWith(status: Int = 500, retryable: Boolean = true) = apply { behaviour = Behaviour.Fail(status, retryable) }

    fun hang() = apply { behaviour = Behaviour.Hang }

    /** An answer that is not the expected JSON: no ideas came out of it. */
    fun invalidJson(inputTokens: Int = 100, outputTokens: Int = 50) = apply {
        behaviour = Behaviour.Answer(emptyList(), inputTokens, outputTokens)
    }

    fun delay(duration: Duration) = apply { delay = duration }

    fun reset() = apply {
        behaviour = Behaviour.Answer(emptyList(), 0, 0)
        delay = Duration.ZERO
        callCount.set(0)
        received = null
    }

    override fun generate(prompt: RenderedPrompt): ModelReply {
        callCount.incrementAndGet()
        received = prompt
        if (!delay.isZero) Thread.sleep(delay.toMillis())
        return when (val current = behaviour) {
            is Behaviour.Answer -> ModelReply(current.ideas, current.inputTokens, current.outputTokens)
            is Behaviour.Fail -> throw AiAttemptFailed(current.retryable, message = "HTTP ${current.status}")
            Behaviour.Hang -> hangUntilInterrupted()
        }
    }

    private fun hangUntilInterrupted(): Nothing {
        Thread.sleep(Long.MAX_VALUE)
        error("Interrupted sleeps throw before this point")
    }
}
