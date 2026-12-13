package ar.melocoton.shared.infrastructure.web

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/**
 * Behind the platform proxy the login limit must count the real client (DI-36). MockMvc does not
 * run Tomcat's valves, so this test talks to a real port. The request comes from loopback, which
 * Tomcat treats as an internal proxy, so its forwarded headers are honored. The limiter keeps state
 * for the whole context: each test uses its own addresses.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["melocoton.rate-limit.login-per-ip=30"],
)
class ForwardedHeadersTest(@LocalServerPort private val port: Int) {

    private val client = HttpClient.newHttpClient()

    private fun loginForwardedFor(forwardedFor: String, proto: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/auth/login"))
            .header("Content-Type", "application/json")
            .header("X-Forwarded-For", forwardedFor)
            .POST(HttpRequest.BodyPublishers.ofString("""{"email":"nadie@test.local","password":"x"}"""))
        if (proto != null) builder.header("X-Forwarded-Proto", proto)
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `DI36 behind the proxy the login limit counts the forwarded client IP`() {
        repeat(30) { assertThat(loginForwardedFor("203.0.113.10").statusCode()).isEqualTo(401) }

        assertThat(loginForwardedFor("203.0.113.10").statusCode()).isEqualTo(429)
    }

    @Test
    fun `DI36 another forwarded client is not affected`() {
        repeat(31) { loginForwardedFor("203.0.113.11") }

        assertThat(loginForwardedFor("203.0.113.12").statusCode()).isEqualTo(401)
    }

    @Test
    fun `DI36 a forged leading X-Forwarded-For entry does not escape the limit`() {
        repeat(31) { loginForwardedFor("203.0.113.20") }

        assertThat(loginForwardedFor("198.51.100.1, 203.0.113.20").statusCode()).isEqualTo(429)
    }

    @Test
    fun `RNF06 a request forwarded as https gets HSTS`() {
        val response = loginForwardedFor("203.0.113.30", proto = "https")

        assertThat(response.headers().firstValue("Strict-Transport-Security")).isPresent
    }
}
