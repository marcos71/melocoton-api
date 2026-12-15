package ar.melocoton.assistant.infrastructure.ai

import ar.melocoton.assistant.domain.ProposedIdea
import ar.melocoton.assistant.domain.Technique
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.web.client.ResourceAccessException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
private const val API_KEY_HEADER = "x-goog-api-key"

/**
 * One attempt against the Gemini API (02, 7.2). The key goes only in a header, never in the URL, and nothing of
 * the prompt, the answer or the key is logged (RNF-23). The answer is requested as JSON with a response schema,
 * and it is still validated by the caller: the schema is a help, not a guarantee (RNF-24).
 *
 * A 429, a 5xx and an I/O failure are transient. Any other 4xx means the key, the model or the request is wrong:
 * it is logged as an error (the alert to monitoring of CU-IA1 4b) and not retried.
 */
class GeminiProvider(
    private val restClient: RestClient,
    private val properties: AiProperties,
    private val baseUrl: String = BASE_URL,
) : AiModelClient {

    private val log = LoggerFactory.getLogger(javaClass)
    private val json = JsonMapper.builder().build()

    override val model: String get() = properties.gemini.model

    override fun generate(prompt: RenderedPrompt): ModelReply {
        val response = post(prompt)
        val root = parse(response) ?: return ModelReply(emptyList(), 0, 0)
        val usage = root.path("usageMetadata")
        return ModelReply(
            ideas = ideasOf(root),
            inputTokens = usage.path("promptTokenCount").asInt(0),
            outputTokens = usage.path("candidatesTokenCount").asInt(0) + usage.path("thoughtsTokenCount").asInt(0),
        )
    }

    private fun post(prompt: RenderedPrompt): String? {
        try {
            return restClient.post().uri("$baseUrl/models/{model}:generateContent", model)
                .header(API_KEY_HEADER, properties.gemini.apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(requestBody(prompt))
                .retrieve().body(String::class.java)
        } catch (e: RestClientResponseException) {
            val status = e.statusCode.value()
            val retryable = e.statusCode.is5xxServerError || e.statusCode == HttpStatus.TOO_MANY_REQUESTS
            if (!retryable) log.error("The AI provider rejected the request: HTTP {}", status)
            throw AiAttemptFailed(retryable, message = "HTTP $status")
        } catch (e: ResourceAccessException) {
            throw AiAttemptFailed(retryable = true, message = "I/O failure: ${e.javaClass.simpleName}")
        }
    }

    private fun requestBody(prompt: RenderedPrompt): Map<String, Any> = mapOf(
        "systemInstruction" to mapOf("parts" to listOf(mapOf("text" to prompt.system))),
        "contents" to listOf(mapOf("role" to "user", "parts" to listOf(mapOf("text" to prompt.user)))),
        "generationConfig" to mapOf(
            "responseMimeType" to "application/json",
            "responseSchema" to responseSchema(prompt.count),
            "maxOutputTokens" to prompt.maxOutputTokens,
        ),
    )

    private fun responseSchema(count: Int): Map<String, Any> = mapOf(
        "type" to "OBJECT",
        "properties" to mapOf(
            "ideas" to mapOf(
                "type" to "ARRAY",
                "maxItems" to count,
                "items" to mapOf(
                    "type" to "OBJECT",
                    "properties" to mapOf(
                        "title" to mapOf("type" to "STRING"),
                        "description" to mapOf("type" to "STRING"),
                        "technique" to mapOf("type" to "STRING", "enum" to Technique.entries.map { it.name }),
                    ),
                    "required" to listOf("title", "description", "technique"),
                ),
            ),
        ),
        "required" to listOf("ideas"),
    )

    private fun parse(text: String?): JsonNode? = try {
        text?.let(json::readTree)
    } catch (e: JacksonException) {
        null
    }

    /** The ideas of the answer, or none when it was blocked, empty or is not the JSON asked for. */
    private fun ideasOf(root: JsonNode): List<ProposedIdea> {
        val answer = root.path("candidates").path(0).path("content").path("parts")
            .joinToString("") { it.path("text").asString("") }
        val ideas = parse(answer)?.path("ideas")?.takeIf { it.isArray } ?: return emptyList()
        return ideas.toList().map {
            ProposedIdea(it.stringOrNull("title"), it.stringOrNull("description"), it.stringOrNull("technique"))
        }
    }

    private fun JsonNode.stringOrNull(field: String): String? = path(field).takeIf { it.isString }?.asString()
}
