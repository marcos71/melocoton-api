package ar.melocoton.assistant.infrastructure.ai

import ar.melocoton.assistant.application.port.AiProviderOutcome
import ar.melocoton.assistant.domain.AiPricing
import ar.melocoton.assistant.domain.IdeaPrompt
import ar.melocoton.assistant.domain.IdeaQuery
import ar.melocoton.assistant.domain.PromptPiece
import ar.melocoton.assistant.domain.SEED_IDEAS
import io.github.resilience4j.bulkhead.Bulkhead
import io.github.resilience4j.bulkhead.BulkheadConfig
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig
import io.github.resilience4j.timelimiter.TimeLimiter
import io.github.resilience4j.timelimiter.TimeLimiterConfig
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class GuardedAiProviderTest {
    private val fake = FakeProvider()
    private val executor = Executors.newFixedThreadPool(4)
    private val prompt = IdeaPrompt.of(listOf(PromptPiece("Bowl", "con asa", "En proceso")), IdeaQuery.of("una taza", 2))
    private val pricing = AiPricing(BigDecimal("1.00"), BigDecimal("2.00"))
    private val seeds = SEED_IDEAS.take(2)

    @AfterEach
    fun shutdown() {
        executor.shutdownNow()
    }

    private fun provider(
        attemptTimeout: Duration = Duration.ofSeconds(2),
        maxConcurrentCalls: Int = 4,
        queueWait: Duration = Duration.ofMillis(50),
        circuitBreaker: CircuitBreaker = breaker(),
    ) = GuardedAiProvider(
        client = fake,
        renderer = IdeaPromptRenderer(maxOutputTokens = 800),
        pricing = pricing,
        circuitBreaker = circuitBreaker,
        bulkhead = Bulkhead.of("t", BulkheadConfig.custom().maxConcurrentCalls(maxConcurrentCalls).maxWaitDuration(queueWait).build()),
        timeLimiter = TimeLimiter.of(TimeLimiterConfig.custom().timeoutDuration(attemptTimeout).cancelRunningFuture(true).build()),
        executor = executor,
        retryDelay = Duration.ofMillis(10),
    )

    private fun breaker() = CircuitBreaker.of(
        "t",
        CircuitBreakerConfig.custom()
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.TIME_BASED)
            .slidingWindowSize(60)
            .minimumNumberOfCalls(5)
            .failureRateThreshold(100f)
            .waitDurationInOpenState(Duration.ofSeconds(60))
            .build(),
    )

    @Test
    fun `RF65_validAnswerComesBackWithItsUsage`() {
        fake.answer(seeds, inputTokens = 1_000_000, outputTokens = 500_000)

        val outcome = provider().requestIdeas(prompt)

        assertThat(outcome).isInstanceOf(AiProviderOutcome.Answered::class.java)
        assertThat((outcome as AiProviderOutcome.Answered).ideas).isEqualTo(seeds)
        assertThat(outcome.usage.model).isEqualTo("fake-model")
        assertThat(outcome.usage.retries).isEqualTo(0)
        assertThat(outcome.usage.costUsd).isEqualByComparingTo("2.000000")
    }

    @Test
    fun `RF67_retriesOnceOnRetryableFailure`() {
        fake.failWith(500, retryable = true)

        val outcome = provider().requestIdeas(prompt)

        assertThat(outcome).isInstanceOf(AiProviderOutcome.Failed::class.java)
        assertThat(fake.calls).isEqualTo(2)
        assertThat(outcome.usage.retries).isEqualTo(1)
        assertThat(outcome.usage.model).isEqualTo("fake-model")
    }

    @Test
    fun `RF67_noRetryOn401`() {
        fake.failWith(401, retryable = false)

        val outcome = provider().requestIdeas(prompt)

        assertThat(outcome).isInstanceOf(AiProviderOutcome.Failed::class.java)
        assertThat(fake.calls).isEqualTo(1)
        assertThat(outcome.usage.retries).isEqualTo(0)
    }

    @Test
    fun `RF67_invalidAnswerIsRetriedThenFails`() {
        fake.invalidJson(inputTokens = 100, outputTokens = 50)

        val outcome = provider().requestIdeas(prompt)

        assertThat(outcome).isInstanceOf(AiProviderOutcome.Failed::class.java)
        assertThat(fake.calls).isEqualTo(2)
        assertThat(outcome.usage.inputTokens).isEqualTo(200)
        assertThat(outcome.usage.outputTokens).isEqualTo(100)
    }

    @Test
    fun `RF69_timeoutIsRecordedWithMaxCost`() {
        fake.hang()
        val rendered = IdeaPromptRenderer(800).render(prompt)

        val outcome = provider(attemptTimeout = Duration.ofMillis(100)).requestIdeas(prompt)

        assertThat(outcome).isInstanceOf(AiProviderOutcome.Failed::class.java)
        assertThat(fake.calls).isEqualTo(2)
        assertThat(outcome.usage.inputTokens).isEqualTo(2 * rendered.estimatedInputTokens())
        assertThat(outcome.usage.outputTokens).isEqualTo(2 * 800)
        assertThat(outcome.usage.costUsd).isEqualByComparingTo(pricing.cost(outcome.usage.inputTokens, outcome.usage.outputTokens))
        assertThat(outcome.usage.costUsd).isGreaterThan(BigDecimal.ZERO)
    }

    @Test
    fun `CP26_circuitOpensAfterFiveFailuresAndSkipsTheProvider`() {
        fake.failWith(500, retryable = false)
        val guarded = provider()
        repeat(5) { guarded.requestIdeas(prompt) }
        assertThat(fake.calls).isEqualTo(5)

        val outcome = guarded.requestIdeas(prompt)

        assertThat(outcome).isInstanceOf(AiProviderOutcome.Failed::class.java)
        assertThat(fake.calls).isEqualTo(5)
        assertThat(outcome.usage.model).isNull()
        assertThat(outcome.usage.costUsd).isEqualByComparingTo(BigDecimal.ZERO)
        assertThat(outcome.usage.retries).isEqualTo(0)
    }

    @Test
    fun `CP26_invalidAnswersAlsoOpenTheCircuit`() {
        fake.invalidJson()
        val guarded = provider()
        repeat(3) { guarded.requestIdeas(prompt) } // two attempts each: the fifth call opens it

        guarded.requestIdeas(prompt)

        assertThat(fake.calls).isEqualTo(5)
    }

    @Test
    fun `RF67_fullBulkheadFailsWithoutCalling`() {
        fake.answer(seeds).delay(Duration.ofMillis(800))
        val guarded = provider(maxConcurrentCalls = 1, queueWait = Duration.ofMillis(50))
        val busy = Thread { guarded.requestIdeas(prompt) }.apply { start() }
        waitUntil { fake.calls == 1 }

        val outcome = guarded.requestIdeas(prompt)

        assertThat(outcome).isInstanceOf(AiProviderOutcome.Failed::class.java)
        assertThat(outcome.usage.model).isNull()
        assertThat(outcome.usage.costUsd).isEqualByComparingTo(BigDecimal.ZERO)
        assertThat(fake.calls).isEqualTo(1)
        busy.join(TimeUnit.SECONDS.toMillis(5))
    }

    @Test
    fun `RF67_interruptedThreadFailsAndKeepsItsInterruptFlag`() {
        fake.answer(seeds)
        Thread.currentThread().interrupt() // the wait for the model answer throws InterruptedException

        try {
            val outcome = provider().requestIdeas(prompt)

            assertThat(outcome).isInstanceOf(AiProviderOutcome.Failed::class.java)
            assertThat(Thread.currentThread().isInterrupted).isTrue()
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun `RF66_disabledModelFailsWithoutCalling`() {
        val disabled = GuardedAiProvider(
            DisabledAiProvider(), IdeaPromptRenderer(800), pricing, breaker(),
            Bulkhead.ofDefaults("t"), TimeLimiter.ofDefaults(), executor, Duration.ofMillis(1),
        )

        val outcome = disabled.requestIdeas(prompt)

        assertThat(disabled.model).isNull()
        assertThat(outcome).isInstanceOf(AiProviderOutcome.Failed::class.java)
        assertThat(outcome.usage.model).isNull()
    }

    @Test
    fun `RNF22_productionDefaultsAddUpToAtMost26Seconds`() {
        val defaults = AiProperties()

        val worstCase = defaults.queueWait + defaults.attemptTimeout + defaults.retryDelay + defaults.attemptTimeout

        assertThat(worstCase).isLessThanOrEqualTo(Duration.ofSeconds(26))
        assertThat(defaults.maxConcurrentCalls).isEqualTo(4)
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos()
        while (!condition() && System.nanoTime() < deadline) Thread.sleep(10)
        assertThat(condition()).isTrue()
    }
}
