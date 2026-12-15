package ar.melocoton.assistant.infrastructure.ai

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension

@ExtendWith(OutputCaptureExtension::class)
class AiProviderConfigTest {

    private fun contextFor(profile: String) = ApplicationContextRunner()
        .withInitializer { it.environment.setActiveProfiles(profile) }
        .withUserConfiguration(AiProviderConfig::class.java)

    private val bothVariables = arrayOf("melocoton.ai.gemini.api-key=KEY-VALUE", "melocoton.ai.gemini.model=gemini-flash-lite")

    @Test
    fun `RNF23_allSetIsGemini`() {
        contextFor("prod").withPropertyValues(*bothVariables).run { context ->
            assertThat(context.getBean(AiModelClient::class.java)).isInstanceOf(GeminiProvider::class.java)
        }
    }

    @Test
    fun `RNF22_noneSetIsDisabled`(output: CapturedOutput) {
        contextFor("prod").run { context ->
            assertThat(context.getBean(AiModelClient::class.java)).isInstanceOf(DisabledAiProvider::class.java)
            assertThat(context.getBean(AiModelClient::class.java).model).isNull()
        }

        assertThat(output.all).contains("The AI assistant is disabled")
    }

    @Test
    fun `RNF22_partialFailsToStart`() {
        contextFor("prod").withPropertyValues(bothVariables[0]).run { context ->
            assertThat(context).hasFailed()
            val message = generateSequence(context.startupFailure) { it.cause }.last().message
            assertThat(message).contains("GEMINI_MODEL").doesNotContain("GEMINI_API_KEY", "KEY-VALUE")
        }
    }

    @Test
    fun `RNF22_testProfileDoesNotCreateARealClient`() {
        contextFor("test").run { context ->
            assertThat(context.getBeanNamesForType(AiModelClient::class.java)).isEmpty()
        }
    }
}
