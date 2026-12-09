package ar.melocoton.payments.infrastructure.web

import ar.melocoton.payments.application.ListPaymentStandings
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** The Al día / Adeuda standing of the students (CU-17 2b). The role rule is in SecurityConfig: only the lead teacher (D-29). */
@RestController
@RequestMapping("/api/v1/payment-standings")
@Tag(name = "Payments")
@SecurityRequirement(name = "bearerAuth")
class PaymentStandingController(private val listPaymentStandings: ListPaymentStandings) {

    @GetMapping
    @Operation(
        operationId = "listPaymentStandings",
        summary = "The standing of the active monthly students, by name (CU-17 2b, RN-12, DI-120)",
        description = "Inactive students are not listed (DI-122); a drop-in student is listed only with debt from a closed span (DI-174). " +
            "standing and studentId narrow the list when sent.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The students with their standing"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: standing is not a standing",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun list(
        @RequestParam(required = false) standing: PaymentStanding?,
        @RequestParam(required = false) studentId: Long?,
    ): List<PaymentStandingResponse> = listPaymentStandings.list(standing, studentId).map { it.toResponse() }
}
