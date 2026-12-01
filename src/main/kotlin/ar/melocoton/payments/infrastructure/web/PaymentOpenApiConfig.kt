package ar.melocoton.payments.infrastructure.web

import ar.melocoton.payments.domain.ExistingPayment
import ar.melocoton.payments.domain.PossibleDuplicateDetails
import io.swagger.v3.core.converter.ModelConverters
import io.swagger.v3.oas.models.Components
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * The `details` of `possible_duplicate` (DI-23, DI-114) are plain domain classes that the error response
 * only carries as `Any`, so they are added to the contract here. Every field is non-null and marked required.
 */
@Configuration
class PaymentOpenApiConfig {

    @Bean
    fun paymentErrorDetailsCustomizer() = OpenApiCustomizer { openApi ->
        val components = openApi.components ?: Components().also { openApi.components = it }
        listOf(PossibleDuplicateDetails::class.java, ExistingPayment::class.java)
            .flatMap { ModelConverters.getInstance().readAll(it).entries }
            .forEach { (name, schema) ->
                schema.required = schema.properties?.keys?.toList()
                components.addSchemas(name, schema)
            }
    }
}
