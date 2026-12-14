package ar.melocoton.assistant.infrastructure.ai

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.mock.http.client.MockClientHttpRequest
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient

class GeminiProviderTest {
    private val baseUrl = "https://gemini.test/v1beta"
    private val properties = AiProperties(gemini = AiProperties.Gemini(apiKey = "KEY-SECRET-123", model = "gemini-flash-lite"))
    private val prompt = RenderedPrompt(system = "SISTEMA", user = "USUARIO", count = 3, maxOutputTokens = 800)
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val provider = GeminiProvider(builder.build(), properties, baseUrl)
    private val url = "$baseUrl/models/gemini-flash-lite:generateContent"

    private fun answer(text: String, usage: String = """{"promptTokenCount":10,"candidatesTokenCount":5}""") =
        withSuccess(
            """{"candidates":[{"content":{"parts":[{"text":${quote(text)}}]}}],"usageMetadata":$usage}""",
            MediaType.APPLICATION_JSON,
        )

    private fun quote(text: String) = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    private val oneIdea = """{"ideas":[{"title":"Cuenco","description":"Simple","technique":"PINCH","extra":1}]}"""

    @Test
    fun `RNF23_apiKeyTravelsInHeaderNotUrl`() {
        server.expect(requestTo(url)).andExpect(method(HttpMethod.POST))
            .andExpect(header("x-goog-api-key", "KEY-SECRET-123"))
            .andRespond(answer(oneIdea))

        provider.generate(prompt)

        server.verify()
        assertThat(url).doesNotContain("KEY-SECRET-123", "key=")
        assertThat(properties.toString()).doesNotContain("KEY-SECRET-123")
    }

    @Test
    fun `RF66_requestCarriesSchemaAndMaxTokens`() {
        var body = ""
        server.expect(requestTo(url)).andExpect { body = (it as MockClientHttpRequest).bodyAsString }
            .andRespond(answer(oneIdea))

        provider.generate(prompt)

        assertThat(body).contains(
            "\"responseMimeType\":\"application/json\"",
            "\"maxOutputTokens\":800",
            "\"maxItems\":3",
            "\"enum\":[\"PINCH\",\"MOLD\",\"COIL\",\"SLAB\",\"BLOCK\"]",
            "\"systemInstruction\":{\"parts\":[{\"text\":\"SISTEMA\"}]}",
            "USUARIO",
        )
        assertThat(body).doesNotContain("KEY-SECRET-123", "thinking")
    }

    @Test
    fun `RF65_parsesIdeasIgnoringUnknownFields`() {
        server.expect(requestTo(url)).andRespond(answer(oneIdea))

        val reply = provider.generate(prompt)

        assertThat(reply.ideas).hasSize(1)
        assertThat(reply.ideas.single().title).isEqualTo("Cuenco")
        assertThat(reply.ideas.single().technique).isEqualTo("PINCH")
        assertThat(reply.inputTokens).isEqualTo(10)
        assertThat(reply.outputTokens).isEqualTo(5)
    }

    @Test
    fun `RF69_tokensIncludeThoughts`() {
        server.expect(requestTo(url)).andRespond(
            answer(oneIdea, usage = """{"promptTokenCount":10,"candidatesTokenCount":5,"thoughtsTokenCount":7}"""),
        )

        val reply = provider.generate(prompt)

        assertThat(reply.outputTokens).isEqualTo(12)
    }

    @Test
    fun `RF67_429And500AreRetryable`() {
        listOf(HttpStatus.TOO_MANY_REQUESTS, HttpStatus.INTERNAL_SERVER_ERROR, HttpStatus.SERVICE_UNAVAILABLE).forEach { status ->
            server.reset()
            server.expect(requestTo(url)).andRespond(withStatus(status))

            assertThatThrownBy { provider.generate(prompt) }
                .isInstanceOfSatisfying(AiAttemptFailed::class.java) { assertThat(it.retryable).isTrue() }
        }
    }

    @Test
    fun `RF67_401IsNotRetryable`() {
        listOf(HttpStatus.BAD_REQUEST, HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND).forEach { status ->
            server.reset()
            server.expect(requestTo(url)).andRespond(withStatus(status))

            assertThatThrownBy { provider.generate(prompt) }
                .isInstanceOfSatisfying(AiAttemptFailed::class.java) { assertThat(it.retryable).isFalse() }
        }
    }

    @Test
    fun `RF67_malformedTextGivesNoIdeas`() {
        listOf("esto no es json", """{"ideas":"no es una lista"}""", """{"otra":[]}""", "").forEach { text ->
            server.reset()
            server.expect(requestTo(url)).andRespond(answer(text))

            assertThat(provider.generate(prompt).ideas).isEmpty()
        }
    }

    @Test
    fun `RF67_blockedAnswerWithoutCandidatesGivesNoIdeas`() {
        server.expect(requestTo(url)).andRespond(
            withSuccess("""{"promptFeedback":{"blockReason":"SAFETY"},"usageMetadata":{"promptTokenCount":9}}""", MediaType.APPLICATION_JSON),
        )

        val reply = provider.generate(prompt)

        assertThat(reply.ideas).isEmpty()
        assertThat(reply.inputTokens).isEqualTo(9)
    }
}
