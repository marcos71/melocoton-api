package ar.melocoton.shared.infrastructure.mail

import ar.melocoton.shared.infrastructure.web.MovableClock
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.MediaType
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.content
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import java.time.Duration
import java.time.Instant

class GmailAccessTokensTest {

    private val tokenUrl = "https://oauth2.googleapis.com/token"
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val clock = MovableClock(Instant.parse("2026-12-13T12:00:00Z"))
    private val properties = GmailProperties(
        from = "taller@gmail.com",
        gmail = GmailProperties.Gmail(clientId = "client-id", clientSecret = "client-secret", refreshToken = "refresh-token"),
    )
    private val tokens = GmailAccessTokens(builder.build(), properties, clock)

    private fun tokenResponse(token: String, expiresIn: Int = 3600) =
        withSuccess("""{"access_token":"$token","expires_in":$expiresIn,"token_type":"Bearer"}""", MediaType.APPLICATION_JSON)

    @Test
    fun `DI13 exchanges the refresh token for an access token`() {
        val expectedForm = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "refresh_token")
            add("client_id", "client-id")
            add("client_secret", "client-secret")
            add("refresh_token", "refresh-token")
        }
        server.expect(requestTo(tokenUrl)).andExpect(method(HttpMethod.POST))
            .andExpect(content().formData(expectedForm))
            .andRespond(tokenResponse("access-1"))

        assertThat(tokens.get()).isEqualTo("access-1")

        server.verify()
    }

    @Test
    fun `DI13 caches the access token until shortly before it expires`() {
        server.expect(ExpectedCount.once(), requestTo(tokenUrl)).andRespond(tokenResponse("access-1", expiresIn = 3600))
        server.expect(ExpectedCount.once(), requestTo(tokenUrl)).andRespond(tokenResponse("access-2", expiresIn = 3600))

        val first = tokens.get()
        clock.advance(Duration.ofSeconds(3600 - 61))
        val stillCached = tokens.get()
        clock.advance(Duration.ofSeconds(2))
        val refreshed = tokens.get()

        assertThat(listOf(first, stillCached, refreshed)).containsExactly("access-1", "access-1", "access-2")
        server.verify()
    }

    @Test
    fun `DI13 an invalidated token is requested again`() {
        server.expect(ExpectedCount.twice(), requestTo(tokenUrl)).andRespond(tokenResponse("access-1"))

        tokens.get()
        tokens.invalidate()
        tokens.get()

        server.verify()
    }

    @Test
    fun `DI13 invalid_grant is reported as non-retryable and names GMAIL_REFRESH_TOKEN`() {
        server.expect(requestTo(tokenUrl))
            .andRespond(withBadRequest().contentType(MediaType.APPLICATION_JSON).body("""{"error":"invalid_grant"}"""))

        assertThatThrownBy { tokens.get() }
            .isInstanceOf(GmailAuthorizationRevokedException::class.java)
            .hasMessageContaining("renew GMAIL_REFRESH_TOKEN")
            .message().doesNotContain("refresh-token", "client-secret")
    }
}
