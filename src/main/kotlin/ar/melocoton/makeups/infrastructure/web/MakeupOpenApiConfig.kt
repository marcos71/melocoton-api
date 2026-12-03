package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.bookings.domain.LateCancellationDetails
import ar.melocoton.makeups.domain.InArrearsDetails
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The `details` of `in_arrears` and of the confirmable late cancellation (DI-22, DI-23) are plain domain
 * classes that the error response only carries as `Any`, so they are added to the contract here.
 * Every field is non-null and marked required.
 */
@Configuration
class MakeupOpenApiConfig {

    @Bean
    fun makeupErrorDetailsCustomizer() = OpenApiCustomizer { openApi ->
        val components = openApi.components ?: Components().also { openApi.components = it }
        listOf(InArrearsDetails::class.java, LateCancellationDetails::class.java)
            .flatMap { ModelConverters.getInstance().readAll(it).entries }
            .forEach { (name, schema) ->
                schema.required = schema.properties?.keys?.toList()
                components.addSchemas(name, schema)
            }
    }
}
