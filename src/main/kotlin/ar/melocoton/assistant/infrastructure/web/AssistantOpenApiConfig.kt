package ar.melocoton.assistant.infrastructure.web

import ar.melocoton.assistant.domain.AssistantLimitDetails
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The `details` of `monthly_limit_reached` (DI-23) is a plain domain class that the error response only carries
 * as `Any`, so it is added to the contract here. Every field is non-null and marked required.
 */
@Configuration
class AssistantOpenApiConfig {

    @Bean
    fun assistantErrorDetailsCustomizer() = OpenApiCustomizer { openApi ->
        val components = openApi.components ?: Components().also { openApi.components = it }
        ModelConverters.getInstance().readAll(AssistantLimitDetails::class.java).forEach { (name, schema) ->
            schema.required = schema.properties?.keys?.toList()
            components.addSchemas(name, schema)
        }
    }
}
