package ar.melocoton.payments.infrastructure.web

import ar.melocoton.payments.application.GetPayableItems
import ar.melocoton.payments.application.GetStudentPayments
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The payments of one student, read by the lead teacher (CU-16, CU-17 2c). The role rule is in SecurityConfig:
 * everything under /students that is not /me is the lead teacher's (D-29, DI-34).
 */
@RestController
@RequestMapping("/api/v1/students/{id}")
@Tag(name = "Payments")
@SecurityRequirement(name = "bearerAuth")
class StudentPaymentController(
    private val getStudentPayments: GetStudentPayments,
    private val getPayableItems: GetPayableItems,
) {

    @GetMapping("/payments")
    @Operation(
        operationId = "getStudentPayments",
        summary = "A student's payments and standing (CU-17 2c, RN-12, RN-11)",
        description = "paymentStanding and owedMonths are null and empty only when the student has no monthly span at all (DI-111, DI-174). " +
            "A drop-in student also gets each of their classes with its prepayment status.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The payments and the standing"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun payments(@PathVariable id: Long): StudentPaymentsResponse = getStudentPayments.get(id).toResponse()

    @GetMapping("/payable-items")
    @Operation(
        operationId = "getPayableItems",
        summary = "The months and drop-in classes that can be paid now (CU-16 step 2, DI-127)",
        description = "Months are the owed ones plus the current one when unpaid, oldest first. An inactive student has none (DI-112).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The payable months and classes"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun payableItems(@PathVariable id: Long): PayableItemsResponse = getPayableItems.get(id).toResponse()
}
