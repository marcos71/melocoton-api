package ar.melocoton.shared.infrastructure.mail

import ar.melocoton.shared.application.port.Mail
import ar.melocoton.shared.application.port.Mailer
import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.slf4j.LoggerFactory
import org.springframework.core.retry.RetryException
import org.springframework.core.retry.RetryPolicy
import org.springframework.core.retry.RetryTemplate
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.Properties
import java.util.concurrent.Executor

private const val SEND_URL = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send"
private const val MAX_RETRIES = 2L
private const val BACKOFF_MULTIPLIER = 4.0
private const val CHARSET = "UTF-8"

/**
 * Production mailer (DI-13): sends through the Gmail API with the account of the workshop.
 *
 * It sends in the background, after the transaction that asked for the email: three attempts with 5 s timeouts
 * can take about 20 s, longer than the PWA waits. The email is best effort (the caller does not learn of a
 * failure), so a failure is only logged.
 *
 * Gmail's `messages.send` has no idempotency key: a retry after a timeout whose request did arrive can deliver
 * the email twice. That is accepted.
 *
 * Logs carry the subject and the failure cause, never the recipient, the body (it holds the link token) or any
 * credential (RNF-23).
 */
class GmailMailer(
    private val restClient: RestClient,
    private val tokens: GmailAccessTokens,
    private val executor: Executor,
    private val properties: GmailProperties,
    private val sendUrl: String = SEND_URL,
) : Mailer {

    private val log = LoggerFactory.getLogger(javaClass)

    private val retries = RetryTemplate(
        RetryPolicy.builder()
            .maxRetries(MAX_RETRIES)
            .delay(properties.retryDelay)
            .multiplier(BACKOFF_MULTIPLIER)
            .predicate(::isRetryable)
            .build(),
    )

    override fun send(mail: Mail) {
        executor.execute { deliver(mail) }
    }

    private fun deliver(mail: Mail) {
        try {
            val raw = encode(mail)
            retries.execute<Unit> { post(raw) }
            log.info("Email sent. Subject: {}", mail.subject)
        } catch (e: RetryException) {
            logFailure(mail, e.lastException)
        } catch (e: Exception) {
            logFailure(mail, e)
        }
    }

    private fun post(raw: String) {
        try {
            restClient.post().uri(sendUrl)
                .header(HttpHeaders.AUTHORIZATION, "Bearer ${tokens.get()}")
                .contentType(MediaType.APPLICATION_JSON)
                .body(mapOf("raw" to raw))
                .retrieve().toBodilessEntity()
        } catch (e: HttpClientErrorException.Unauthorized) {
            tokens.invalidate()
            throw e
        }
    }

    /** Transient failures only: a 4xx other than 401 and 429, and a revoked refresh token, would fail again. */
    private fun isRetryable(failure: Throwable): Boolean = when (failure) {
        is ResourceAccessException, is HttpServerErrorException -> true
        is HttpClientErrorException ->
            failure.statusCode == HttpStatus.UNAUTHORIZED || failure.statusCode == HttpStatus.TOO_MANY_REQUESTS
        else -> false
    }

    private fun encode(mail: Mail): String {
        val message = MimeMessage(Session.getInstance(Properties()))
        message.setFrom(utf8Personal(InternetAddress(properties.from)))
        message.setRecipient(Message.RecipientType.TO, InternetAddress(mail.to, true))
        message.setSubject(mail.subject, CHARSET)
        message.setText(mail.body, CHARSET)
        val bytes = ByteArrayOutputStream().also { message.writeTo(it) }.toByteArray()
        return Base64.getUrlEncoder().encodeToString(bytes)
    }

    /** A display name such as `Melocotón` needs its encoding set, or it goes out as mojibake. */
    private fun utf8Personal(address: InternetAddress) =
        address.personal?.let { InternetAddress(address.address, it, CHARSET) } ?: address

    private fun logFailure(mail: Mail, failure: Throwable?) {
        log.error("Email not sent. Subject: {}. Cause: {}", mail.subject, describe(failure))
    }

    /** Never the exception message: Google's error body and address errors can echo the recipient. */
    private fun describe(failure: Throwable?) = when (failure) {
        is GmailAuthorizationRevokedException -> failure.message
        is RestClientResponseException -> "HTTP ${failure.statusCode.value()}"
        else -> failure?.javaClass?.simpleName
    }
}
