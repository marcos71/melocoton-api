package ar.melocoton.assistant.infrastructure.ai

import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.http.HttpClient
import java.time.Duration

/** A client whose read times out after [timeout], as a backstop to the time limit of the guard. */
internal fun geminiRestClient(timeout: Duration): RestClient {
    val factory = JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(timeout).build())
    factory.setReadTimeout(timeout)
    return RestClient.builder().requestFactory(factory).build()
}

/**
 * The model of every profile but `test`, which uses [FakeProvider]. The API must start without a key so that a
 * deploy can come up before the assistant is set up, but a half-set configuration is a mistake and stops the start.
 */
@Configuration
@Profile("!test")
@EnableConfigurationProperties(AiProperties::class)
class AiProviderConfig {

    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun aiModelClient(properties: AiProperties): AiModelClient {
        val missing = properties.missing()
        return when {
            missing.isEmpty() -> GeminiProvider(geminiRestClient(properties.attemptTimeout), properties)
            missing.size == ALL_SETTINGS -> {
                log.warn("The AI assistant is disabled: GEMINI_API_KEY and GEMINI_MODEL are not set; every query gets the seed ideas")
                DisabledAiProvider()
            }
            else -> throw IllegalStateException("Incomplete AI configuration, missing: ${missing.joinToString()}")
        }
    }

    private companion object {
        const val ALL_SETTINGS = 2
    }
}
