package ar.melocoton.assistant.infrastructure.ai

import ar.melocoton.assistant.application.port.AiProvider
import ar.melocoton.assistant.application.port.AiProviderOutcome
import ar.melocoton.assistant.application.port.AiUsage
import ar.melocoton.assistant.domain.AiPricing
import ar.melocoton.assistant.domain.Idea
import ar.melocoton.assistant.domain.IdeaPrompt
import ar.melocoton.assistant.domain.validateAnswer
import io.github.resilience4j.bulkhead.Bulkhead
import io.github.resilience4j.circuitbreaker.CallNotPermittedException
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.github.resilience4j.timelimiter.TimeLimiter
import org.slf4j.LoggerFactory
import org.springframework.core.retry.RetryPolicy
import org.springframework.core.retry.RetryTemplate
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeoutException

/**
 * The AI provider of 02, 1.1 (RNF-22): a bulkhead per query, at most two attempts, and for each attempt a circuit
 * breaker around a time limit around the model call. A query takes at most 5 s (queue) + 10 s + 1 s + 10 s.
 *
 * It never throws: any failure becomes [AiProviderOutcome.Failed] and the caller serves the seed ideas.
 * Logs carry counts and the failure class only, never the query, the prompt, the answer or the key (RNF-23).
 */
@Suppress("LongParameterList")
class GuardedAiProvider(
    private val client: AiModelClient,
    private val renderer: IdeaPromptRenderer,
    private val pricing: AiPricing,
    private val circuitBreaker: CircuitBreaker,
    private val bulkhead: Bulkhead,
    private val timeLimiter: TimeLimiter,
    private val executor: ExecutorService,
    retryDelay: Duration,
) : AiProvider {

    private val log = LoggerFactory.getLogger(javaClass)

    private val retries = RetryTemplate(
        RetryPolicy.builder()
            .maxRetries(MAX_RETRIES)
            .delay(retryDelay)
            .predicate { it is AiAttemptFailed && it.retryable }
            .build(),
    )

    override val model: String? get() = client.model

    override fun requestIdeas(prompt: IdeaPrompt): AiProviderOutcome {
        val startedAt = System.nanoTime()
        val spent = Consumption()
        val ideas = try {
            answerOrNull(prompt, spent)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        } catch (e: Exception) {
            log.warn("AI query failed unexpectedly: {}", e.javaClass.simpleName)
            null
        }
        val usage = spent.toUsage(startedAt)
        return if (ideas == null) AiProviderOutcome.Failed(usage) else AiProviderOutcome.Answered(ideas, usage)
    }

    private fun answerOrNull(prompt: IdeaPrompt, spent: Consumption): List<Idea>? {
        if (client.model == null) return null
        if (!bulkhead.tryAcquirePermission()) {
            log.warn("AI query skipped: every slot of the model is busy")
            return null
        }
        try {
            val rendered = renderer.render(prompt)
            return retries.execute<List<Idea>> { attempt(rendered, spent) }
        } catch (e: Exception) {
            // The retry template wraps the interruption, so the flag would be lost without this.
            if (e.causes().any { it is InterruptedException }) Thread.currentThread().interrupt()
            log.warn("AI query failed after {} attempt(s): {}", spent.attempts, describe(e))
            return null
        } finally {
            bulkhead.onComplete()
        }
    }

    /** One attempt. Only a permitted one counts: with the circuit open nothing reaches the provider. */
    private fun attempt(rendered: RenderedPrompt, spent: Consumption): List<Idea> {
        try {
            return circuitBreaker.executeCallable { timedCallAndValidation(rendered, spent) }
        } catch (e: CallNotPermittedException) {
            throw AiAttemptFailed(retryable = false, message = "The circuit breaker is open")
        }
    }

    /** Inside the breaker, so that an unusable answer is recorded as one failure and not as a success (RF-67). */
    private fun timedCallAndValidation(rendered: RenderedPrompt, spent: Consumption): List<Idea> {
        spent.attempts++
        val reply = try {
            timeLimiter.executeFutureSupplier { executor.submit<ModelReply> { client.generate(rendered) } }
        } catch (e: TimeoutException) {
            spent.add(rendered.estimatedInputTokens(), rendered.maxOutputTokens)
            throw AiAttemptFailed(retryable = true, message = "The model did not answer in time")
        } catch (e: AiAttemptFailed) {
            spent.add(e.inputTokens, e.outputTokens)
            throw e
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Exception) {
            throw AiAttemptFailed(retryable = true, message = "The call to the model failed: ${e.javaClass.simpleName}")
        }
        spent.add(reply.inputTokens, reply.outputTokens)
        return validateAnswer(reply.ideas, rendered.count)
            ?: throw AiAttemptFailed(retryable = true, message = "The answer is not valid")
    }

    private fun Throwable.causes(): Sequence<Throwable> = generateSequence(this) { it.cause?.takeIf { cause -> cause !== it } }

    private fun describe(failure: Throwable): String = failure.cause?.takeIf { failure !is AiAttemptFailed }?.javaClass?.simpleName
        ?: failure.message ?: failure.javaClass.simpleName

    /** What the attempts of one query have used, added up. */
    private inner class Consumption {
        var attempts = 0
        private var inputTokens = 0
        private var outputTokens = 0

        fun add(input: Int, output: Int) {
            inputTokens += input
            outputTokens += output
        }

        fun toUsage(startedAtNanos: Long) = AiUsage(
            model = client.model.takeIf { attempts > 0 },
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            costUsd = pricing.cost(inputTokens, outputTokens),
            retries = maxOf(0, attempts - 1),
            latencyMs = Duration.ofNanos(System.nanoTime() - startedAtNanos).toMillis().toInt(),
        )
    }

    private companion object {
        const val MAX_RETRIES = 1L
    }
}
