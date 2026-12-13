package ar.melocoton.shared.infrastructure.mail

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Production mail settings (DI-13), from `melocoton.mail` in application.yml. Every value is optional so that
 * development and test start without them; [missing] tells which ones a production run lacks.
 *
 * @param timeout connect and read timeout of each call to Google (02: 5 s)
 * @param retryDelay wait before the first retry; each next wait is four times longer (02: 1 s and 4 s)
 */
@ConfigurationProperties("melocoton.mail")
data class GmailProperties(
    val from: String = "",
    val gmail: Gmail = Gmail(),
    val timeout: Duration = Duration.ofSeconds(5),
    val retryDelay: Duration = Duration.ofSeconds(1),
) {
    data class Gmail(
        val clientId: String = "",
        val clientSecret: String = "",
        val refreshToken: String = "",
    ) {
        /** Keeps the secrets out of logs and error pages. */
        override fun toString() = "Gmail(clientId=$clientId, clientSecret=***, refreshToken=***)"
    }

    /** The names of the environment variables that are blank, never their values. */
    fun missing(): List<String> = listOf(
        "MAIL_FROM" to from,
        "GMAIL_CLIENT_ID" to gmail.clientId,
        "GMAIL_CLIENT_SECRET" to gmail.clientSecret,
        "GMAIL_REFRESH_TOKEN" to gmail.refreshToken,
    ).filter { (_, value) -> value.isBlank() }.map { (name, _) -> name }
}
