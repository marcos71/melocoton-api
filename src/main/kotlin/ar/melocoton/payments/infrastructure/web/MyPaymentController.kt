package ar.melocoton.payments.infrastructure.web

import ar.melocoton.payments.application.GetStudentPayments
import ar.melocoton.shared.domain.SessionUser
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The student's own payments (RF-36). The role rule is in SecurityConfig; the student is the session user and never sends an id (DI-28). */
@RestController
@RequestMapping("/api/v1/students/me/payments")
@Tag(name = "My payments")
@SecurityRequirement(name = "bearerAuth")
class MyPaymentController(private val getStudentPayments: GetStudentPayments) {

    @GetMapping
    @Operation(
        operationId = "getMyPayments",
        summary = "The student's own payments and standing (RF-36, RN-12)",
        description = "The same data as the lead teacher sees for the student: the payments, the standing and, for a " +
            "drop-in student, each class with its prepayment status.",
    )
    @ApiResponses(ApiResponse(responseCode = "200", description = "The payments and the standing"))
    fun get(@AuthenticationPrincipal user: SessionUser): StudentPaymentsResponse = getStudentPayments.get(user.userId).toResponse()
}
