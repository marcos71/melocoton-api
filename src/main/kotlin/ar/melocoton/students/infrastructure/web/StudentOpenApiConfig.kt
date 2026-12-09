package ar.melocoton.students.infrastructure.web

import ar.melocoton.auth.domain.EmailAlreadyUsedDetails
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The `details` of `email_already_used` for a student's email (DI-59, DI-23) is a plain domain class that no endpoint
 * returns directly, so it is added to the contract here. Every field is non-null and marked required.
 */
@Configuration
class StudentOpenApiConfig {

    @Bean
    fun studentErrorDetailsCustomizer() = OpenApiCustomizer { openApi ->
        val components = openApi.components ?: Components().also { openApi.components = it }
        listOf(EmailAlreadyUsedDetails::class.java)
            .flatMap { ModelConverters.getInstance().readAll(it).entries }
            .forEach { (name, schema) ->
                schema.required = schema.properties?.keys?.toList()
                components.addSchemas(name, schema)
            }
    }
}
