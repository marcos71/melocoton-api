package ar.melocoton.shared.infrastructure.mail

import ar.melocoton.shared.application.port.Mail
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import jakarta.mail.Message
import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.client.ClientHttpRequest
import org.springframework.mock.http.client.MockClientHttpRequest
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withServerError
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.time.Duration
import java.util.Base64
import java.util.Properties
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@ExtendWith(OutputCaptureExtension::class)
class GmailMailerTest {

    private val sendUrl = "https://gmail.googleapis.com/gmail/v1/users/me/messages/send"
    private val properties = GmailProperties(
        from = "Melocotón <taller@gmail.com>",
        gmail = GmailProperties.Gmail(clientId = "CLIENTID-1", clientSecret = "CLIENTSECRET-ABC", refreshToken = "REFRESHTOKEN-QQQ"),
        timeout = Duration.ofMillis(200),
        retryDelay = Duration.ofMillis(1),
    )
    private val mail = Mail("secret.person@test.local", "Te invitaron a Melocotón", "Entrá con este enlace: BODYLINK-123")
    private val tokens = mockk<GmailAccessTokens>(relaxed = true)
    private val sameThread = Executor { it.run() }
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()

    private fun mailer() = GmailMailer(builder.build(), tokens, sameThread, properties)

    private fun rawOf(request: ClientHttpRequest): ByteArray {
        val body = (request as MockClientHttpRequest).bodyAsString
        val raw = Regex(""""raw":"([^"]+)"""").find(body)!!.groupValues[1]
        return Base64.getUrlDecoder().decode(raw)
    }

    @Test
    fun `DI13 sends a base64url RFC 822 plain-text message with a UTF-8 subject`() {
        every { tokens.get() } returns "ACCESSTOKEN-XYZ"
        var sent: ByteArray? = null
        server.expect(requestTo(sendUrl)).andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer ACCESSTOKEN-XYZ"))
            .andExpect { sent = rawOf(it) }
            .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON))

        mailer().send(mail)

        server.verify()
        val message = MimeMessage(Session.getInstance(Properties()), ByteArrayInputStream(sent!!))
        val from = message.from.single() as InternetAddress
        assertThat(from.address).isEqualTo("taller@gmail.com")
        assertThat(from.personal).isEqualTo("Melocotón")
        assertThat(message.getRecipients(Message.RecipientType.TO).single().toString()).isEqualTo("secret.person@test.local")
        assertThat(message.subject).isEqualTo("Te invitaron a Melocotón")
        assertThat(message.contentType.lowercase()).startsWith("text/plain").contains("charset=utf-8")
        assertThat((message.content as String).trim()).isEqualTo(mail.body)
    }

    @Test
    fun `DI13 a server error is retried twice then logged as failed`(output: CapturedOutput) {
        server.expect(ExpectedCount.times(3), requestTo(sendUrl)).andRespond(withServerError())

        mailer().send(mail)

        server.verify()
        assertThat(output.all).contains("Email not sent. Subject: Te invitaron a Melocotón. Cause: HTTP 500")
    }

    @Test
    fun `DI13 a timeout is retried`() {
        val hits = AtomicInteger()
        val http = HttpServer.create(InetSocketAddress("localhost", 0), 0)
        http.executor = Executors.newCachedThreadPool()
        http.createContext("/send") { exchange ->
            hits.incrementAndGet()
            Thread.sleep(1_000)
            exchange.sendResponseHeaders(200, -1)
            exchange.close()
        }
        http.start()
        try {
            val client = gmailRestClient(RestClient.builder(), properties.timeout)
            val timingOut = GmailMailer(client, tokens, sameThread, properties, sendUrl = "http://localhost:${http.address.port}/send")

            timingOut.send(mail)

            assertThat(hits.get()).isEqualTo(3)
        } finally {
            http.stop(0)
            (http.executor as java.util.concurrent.ExecutorService).shutdownNow()
        }
    }

    @Test
    fun `DI13 a 401 refreshes the token and retries`() {
        every { tokens.get() } returnsMany listOf("expired", "fresh")
        server.expect(requestTo(sendUrl)).andExpect(header("Authorization", "Bearer expired"))
            .andRespond(withStatus(HttpStatus.UNAUTHORIZED))
        server.expect(requestTo(sendUrl)).andExpect(header("Authorization", "Bearer fresh"))
            .andRespond(withSuccess("{}", MediaType.APPLICATION_JSON))

        mailer().send(mail)

        server.verify()
        verify(exactly = 1) { tokens.invalidate() }
    }

    @Test
    fun `DI13 a 403 is not retried`(output: CapturedOutput) {
        server.expect(ExpectedCount.once(), requestTo(sendUrl)).andRespond(withStatus(HttpStatus.FORBIDDEN))

        mailer().send(mail)

        server.verify()
        assertThat(output.all).contains("Cause: HTTP 403")
    }

    @Test
    fun `DI13 a revoked refresh token is not retried and names GMAIL_REFRESH_TOKEN`(output: CapturedOutput) {
        every { tokens.get() } throws GmailAuthorizationRevokedException()

        mailer().send(mail)

        verify(exactly = 1) { tokens.get() }
        assertThat(output.all).contains("renew GMAIL_REFRESH_TOKEN")
    }

    @Test
    fun `RNF23 logs carry neither the recipient, the body, the token nor the client secret`(output: CapturedOutput) {
        every { tokens.get() } returns "ACCESSTOKEN-XYZ"
        server.expect(ExpectedCount.times(3), requestTo(sendUrl)).andRespond(withServerError())
        mailer().send(mail)
        server.reset()
        server.expect(requestTo(sendUrl)).andRespond(withSuccess("{}", MediaType.APPLICATION_JSON))
        mailer().send(mail)
        mailer().send(mail.copy(to = "not an address"))

        assertThat(output.all).contains("Email sent. Subject: Te invitaron a Melocotón")
            .doesNotContain("secret.person@test.local", "BODYLINK-123", "ACCESSTOKEN-XYZ")
            .doesNotContain("CLIENTSECRET-ABC", "REFRESHTOKEN-QQQ", "not an address", "Bearer")
    }
}
