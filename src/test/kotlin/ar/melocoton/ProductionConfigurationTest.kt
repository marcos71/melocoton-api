package ar.melocoton

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.origin.OriginTrackedValue
import org.springframework.core.io.ClassPathResource
import org.springframework.core.io.Resource

/**
 * Guards the production defaults of application.yml, which the `test` profile overrides.
 * The raw values are read without a Spring context, so placeholders stay unresolved.
 */
class ProductionConfigurationTest {

    private fun raw(resource: Resource = ClassPathResource("application.yml")): Map<String, Any> =
        YamlPropertySourceLoader().load("production", resource)
            .flatMap { source ->
                (source.source as Map<*, *>).entries.map { it.key.toString() to unwrap(it.value) }
            }.toMap()

    private fun unwrap(value: Any?): Any = when (value) {
        is OriginTrackedValue -> unwrap(value.value)
        is CharSequence -> value.toString()
        else -> value!!
    }

    private val properties = raw()

    @Test
    fun `DI36 the server honors forwarded headers only from internal proxies`() {
        assertThat(properties["server.forward-headers-strategy"]).isEqualTo("native")
    }

    @Test
    fun `P09 the port comes from PORT and the pools are small`() {
        assertThat(properties["server.port"]).isEqualTo("\${PORT:8080}")
        assertThat(properties["server.tomcat.threads.max"]).isEqualTo(30)
        assertThat(properties["spring.datasource.hikari.maximum-pool-size"]).isEqualTo(5)
        assertThat(properties["spring.datasource.hikari.minimum-idle"]).isEqualTo(1)
    }

    @Test
    fun `P09 the migrations grant to DB_APP_ROLE, falling back to the login user`() {
        assertThat(properties["spring.flyway.placeholders.appRole"])
            .isEqualTo("\${DB_APP_ROLE:\${DB_APP_USER}}")
    }

    @Test
    fun `DI13 a pending task finishes on shutdown`() {
        assertThat(properties["spring.task.execution.shutdown.await-termination"]).isEqualTo(true)
    }

    @Test
    fun `RNF06 the API documentation is closed unless API_DOCS_ENABLED says otherwise`() {
        assertThat(properties["springdoc.api-docs.enabled"]).isEqualTo("\${API_DOCS_ENABLED:false}")
        assertThat(properties["springdoc.swagger-ui.enabled"]).isEqualTo("\${API_DOCS_ENABLED:false}")
    }

    @Test
    fun `DI13 mail and the first lead teacher read their variables and default to empty`() {
        listOf(
            "melocoton.mail.from" to "MAIL_FROM",
            "melocoton.mail.gmail.client-id" to "GMAIL_CLIENT_ID",
            "melocoton.mail.gmail.client-secret" to "GMAIL_CLIENT_SECRET",
            "melocoton.mail.gmail.refresh-token" to "GMAIL_REFRESH_TOKEN",
            "melocoton.bootstrap.lead-teacher.name" to "BOOTSTRAP_LEAD_TEACHER_NAME",
            "melocoton.bootstrap.lead-teacher.email" to "BOOTSTRAP_LEAD_TEACHER_EMAIL",
            "melocoton.bootstrap.lead-teacher.phone" to "BOOTSTRAP_LEAD_TEACHER_PHONE",
            "melocoton.bootstrap.lead-teacher.password" to "BOOTSTRAP_LEAD_TEACHER_PASSWORD",
        ).forEach { (key, variable) -> assertThat(properties[key]).isEqualTo("\${$variable:}") }
    }
}
