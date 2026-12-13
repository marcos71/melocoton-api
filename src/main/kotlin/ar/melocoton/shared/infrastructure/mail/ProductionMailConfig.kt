package ar.melocoton.shared.infrastructure.mail

import ar.melocoton.shared.application.port.Mailer
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import java.net.http.HttpClient
import java.time.Clock
import java.time.Duration
import java.util.concurrent.Executor

/** A client whose connection and read time out after [timeout] (02: 5 s). */
internal fun gmailRestClient(builder: RestClient.Builder, timeout: Duration): RestClient {
    val factory = JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(timeout).build())
    factory.setReadTimeout(timeout)
    return builder.requestFactory(factory).build()
}

/**
 * The mailer of every profile but `dev` and `test`, which use the console (DI-13). The API must start without
 * mail so that a deploy can come up before Gmail is set up, but a half-set configuration is a mistake and
 * stops the start.
 */
@Configuration
@Profile("!dev & !test")
@EnableConfigurationProperties(GmailProperties::class)
class ProductionMailConfig {

    private val log = LoggerFactory.getLogger(javaClass)

    @Bean
    fun mailer(
        properties: GmailProperties,
        restClientBuilder: RestClient.Builder,
        clock: Clock,
        @Qualifier("applicationTaskExecutor") executor: Executor,
    ): Mailer {
        val missing = properties.missing()
        return when {
            missing.isEmpty() -> {
                val restClient = gmailRestClient(restClientBuilder, properties.timeout)
                GmailMailer(restClient, GmailAccessTokens(restClient, properties, clock), executor, properties)
            }
            missing.size == ALL_SETTINGS -> {
                log.warn("Mail is disabled: MAIL_FROM and GMAIL_* are not set; invitations and password resets will not be sent")
                DisabledMailer()
            }
            else -> throw IllegalStateException("Incomplete mail configuration, missing: ${missing.joinToString()}")
        }
    }

    private companion object {
        const val ALL_SETTINGS = 4
    }
}
