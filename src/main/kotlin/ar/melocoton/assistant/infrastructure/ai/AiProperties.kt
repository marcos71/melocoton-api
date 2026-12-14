package ar.melocoton.assistant.infrastructure.ai

import org.springframework.boot.context.properties.ConfigurationProperties
import java.math.BigDecimal
import java.time.Duration

/**
 * Settings of the assistant, from `melocoton.ai` in application.yml (DI-256, DI-257). The Gemini key and model are
 * optional so that development and test start without them; [missing] tells which ones a production run lacks.
 *
 * @param attemptTimeout how long one call to the model may take (02: 10 s)
 * @param retryDelay wait before the single retry (02: 1 s)
 * @param maxConcurrentCalls simultaneous queries to the model, and the size of its thread pool (02: 4)
 * @param queueWait how long a query waits for a free slot before it is served with the seed ideas (02: 5 s)
 * @param maxOutputTokens bound on the answer; it also prices an attempt that timed out
 */
@ConfigurationProperties("melocoton.ai")
data class AiProperties(
    val gemini: Gemini = Gemini(),
    val price: Price = Price(),
    val attemptTimeout: Duration = Duration.ofSeconds(10),
    val retryDelay: Duration = Duration.ofSeconds(1),
    val maxConcurrentCalls: Int = 4,
    val queueWait: Duration = Duration.ofSeconds(5),
    val maxOutputTokens: Int = 800,
    val circuit: Circuit = Circuit(),
) {
    data class Gemini(val apiKey: String = "", val model: String = "") {
        /** Keeps the key out of logs and error pages (RNF-23). */
        override fun toString() = "Gemini(apiKey=***, model=$model)"
    }

    /** US dollars per million tokens; zero while the provider's free tier is used. */
    data class Price(
        val inputUsdPerMillion: BigDecimal = BigDecimal.ZERO,
        val outputUsdPerMillion: BigDecimal = BigDecimal.ZERO,
    )

    /** The breaker opens after [failures] failed calls in a [window] and stays open for [openFor]. */
    data class Circuit(
        val failures: Int = 5,
        val window: Duration = Duration.ofSeconds(60),
        val openFor: Duration = Duration.ofSeconds(60),
    )

    /** The names of the environment variables that are blank, never their values. */
    fun missing(): List<String> = listOf(
        "GEMINI_API_KEY" to gemini.apiKey,
        "GEMINI_MODEL" to gemini.model,
    ).filter { (_, value) -> value.isBlank() }.map { (name, _) -> name }
}
