package ar.melocoton.shared.infrastructure.mail

import ar.melocoton.shared.application.port.Mail
import ar.melocoton.shared.application.port.Mailer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.web.client.RestClient
import java.time.Clock
import java.util.concurrent.Executor

@ExtendWith(OutputCaptureExtension::class)
class ProductionMailConfigTest {

    @Configuration
    class Support {
        // Only what the real app provides: Boot 4 registers no RestClient.Builder bean here.
        @Bean
        fun clock(): Clock = Clock.systemUTC()

        @Bean
        fun applicationTaskExecutor(): Executor = Executor { it.run() }
    }

    private fun contextFor(profile: String) = ApplicationContextRunner()
        .withInitializer { it.environment.setActiveProfiles(profile) }
        .withUserConfiguration(ProductionMailConfig::class.java, ConsoleMailer::class.java, Support::class.java)

    private val allGmailVariables = arrayOf(
        "melocoton.mail.from=Melocotón <taller@gmail.com>",
        "melocoton.mail.gmail.client-id=CLIENTID-VALUE",
        "melocoton.mail.gmail.client-secret=CLIENTSECRET-VALUE",
        "melocoton.mail.gmail.refresh-token=REFRESHTOKEN-VALUE",
    )

    @Test
    fun `DI13 dev and test profiles use the console mailer`() {
        listOf("dev", "test").forEach { profile ->
            contextFor(profile).run { context ->
                assertThat(context.getBean(Mailer::class.java)).isInstanceOf(ConsoleMailer::class.java)
            }
        }
    }

    @Test
    fun `DI13 production without Gmail variables starts with mail disabled and warns`(output: CapturedOutput) {
        contextFor("prod").run { context ->
            assertThat(context.getBean(Mailer::class.java)).isInstanceOf(DisabledMailer::class.java)
        }

        assertThat(output.all).contains("Mail is disabled: MAIL_FROM and GMAIL_* are not set")
    }

    @Test
    fun `DI13 production with every Gmail variable uses Gmail`() {
        contextFor("prod").withPropertyValues(*allGmailVariables).run { context ->
            assertThat(context.getBean(Mailer::class.java)).isInstanceOf(GmailMailer::class.java)
        }
    }

    @Test
    fun `DI13 production mail config needs no RestClient builder bean`() {
        listOf(emptyArray(), allGmailVariables).forEach { variables ->
            contextFor("prod").withPropertyValues(*variables).run { context ->
                assertThat(context).hasNotFailed()
                assertThat(context.getBeanNamesForType(RestClient.Builder::class.java)).isEmpty()
                assertThat(context).hasSingleBean(Mailer::class.java)
            }
        }
    }

    @Test
    fun `DI13 production with some Gmail variables fails naming the missing ones and no values`() {
        contextFor("prod").withPropertyValues(allGmailVariables[0], allGmailVariables[1]).run { context ->
            assertThat(context).hasFailed()
            val message = generateSequence(context.startupFailure) { it.cause }.last().message
            assertThat(message).contains("GMAIL_CLIENT_SECRET", "GMAIL_REFRESH_TOKEN")
                .doesNotContain("MAIL_FROM,", "GMAIL_CLIENT_ID", "CLIENTID-VALUE", "taller@gmail.com")
        }
    }

    @Test
    fun `DI13 the disabled mailer logs an error per unsent mail without recipient or body`(output: CapturedOutput) {
        DisabledMailer().send(Mail("secret.person@test.local", "Asunto", "BODYLINK-123"))

        assertThat(output.all).contains("Email not sent: mail is not configured. Subject: Asunto")
            .doesNotContain("secret.person@test.local", "BODYLINK-123")
    }

    @Test
    fun `DI13 the properties never print their secrets`() {
        val properties = GmailProperties(gmail = GmailProperties.Gmail("CLIENTID", "CLIENTSECRET-VALUE", "REFRESHTOKEN-VALUE"))

        assertThat(properties.toString()).doesNotContain("CLIENTSECRET-VALUE", "REFRESHTOKEN-VALUE")
    }
}
