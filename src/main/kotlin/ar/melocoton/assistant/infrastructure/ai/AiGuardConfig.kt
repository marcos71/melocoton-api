package ar.melocoton.assistant.infrastructure.ai

import ar.melocoton.assistant.application.port.AiProvider
import ar.melocoton.assistant.domain.AiPricing
import io.github.resilience4j.bulkhead.Bulkhead
import io.github.resilience4j.bulkhead.BulkheadConfig
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig
import io.github.resilience4j.timelimiter.TimeLimiter
import io.github.resilience4j.timelimiter.TimeLimiterConfig
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * The thread pool of the model calls, apart from every other pool. It is wrapped, and not a bean of type
 * [ExecutorService], because Boot's own task executor backs off when it finds any other `Executor` bean.
 */
class AiThreadPool(size: Int) : AutoCloseable {
    private val counter = AtomicInteger()

    val executor: ExecutorService = Executors.newFixedThreadPool(size) { task ->
        Thread(task, "ai-model-${counter.incrementAndGet()}").apply { isDaemon = true }
    }

    override fun close() {
        executor.shutdownNow()
    }
}

/** Wires the guard of the AI provider (RNF-22) with the limits of [AiProperties]. The model client comes from [AiProviderConfig]. */
@Configuration
@EnableConfigurationProperties(AiProperties::class)
class AiGuardConfig {

    @Bean
    fun aiCircuitBreaker(properties: AiProperties): CircuitBreaker = CircuitBreaker.of(
        "ai-model",
        CircuitBreakerConfig.custom()
            .slidingWindowType(CircuitBreakerConfig.SlidingWindowType.TIME_BASED)
            .slidingWindowSize(properties.circuit.window.seconds.toInt())
            .minimumNumberOfCalls(properties.circuit.failures)
            .failureRateThreshold(FAILURE_RATE_THRESHOLD)
            .waitDurationInOpenState(properties.circuit.openFor)
            .permittedNumberOfCallsInHalfOpenState(1)
            .build(),
    )

    @Bean
    fun aiBulkhead(properties: AiProperties): Bulkhead = Bulkhead.of(
        "ai-model",
        BulkheadConfig.custom()
            .maxConcurrentCalls(properties.maxConcurrentCalls)
            .maxWaitDuration(properties.queueWait)
            .build(),
    )

    @Bean
    fun aiTimeLimiter(properties: AiProperties): TimeLimiter = TimeLimiter.of(
        TimeLimiterConfig.custom()
            .timeoutDuration(properties.attemptTimeout)
            .cancelRunningFuture(true)
            .build(),
    )

    @Bean
    fun aiThreadPool(properties: AiProperties) = AiThreadPool(properties.maxConcurrentCalls)

    @Bean
    fun aiPricing(properties: AiProperties) = AiPricing(properties.price.inputUsdPerMillion, properties.price.outputUsdPerMillion)

    @Bean
    fun aiProvider(
        client: AiModelClient,
        properties: AiProperties,
        pricing: AiPricing,
        circuitBreaker: CircuitBreaker,
        bulkhead: Bulkhead,
        timeLimiter: TimeLimiter,
        pool: AiThreadPool,
    ): AiProvider = GuardedAiProvider(
        client, IdeaPromptRenderer(properties.maxOutputTokens), pricing,
        circuitBreaker, bulkhead, timeLimiter, pool.executor, properties.retryDelay,
    )

    private companion object {
        /** Opens only when every call of the window failed (a provider that is down, not a bad answer now and then). */
        const val FAILURE_RATE_THRESHOLD = 100f
    }
}
