package ar.melocoton.students.infrastructure.web

import ar.melocoton.shared.domain.SessionUser
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import ar.melocoton.students.application.CancelWithdrawalRequest
import ar.melocoton.students.application.ListMyWithdrawalRequests
import ar.melocoton.students.application.RequestWithdrawal
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** The student's own withdrawal requests (CU-10, RF-20). The student is the session user and never sends an id (DI-28). */
@RestController
@RequestMapping("/api/v1/students/me/withdrawal-requests")
@Tag(name = "My withdrawal requests")
@SecurityRequirement(name = "bearerAuth")
class MyWithdrawalController(
    private val requestWithdrawal: RequestWithdrawal,
    private val cancelWithdrawalRequest: CancelWithdrawalRequest,
    private val listMyWithdrawalRequests: ListMyWithdrawalRequests,
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
        operationId = "requestMyWithdrawal",
        summary = "Ask the lead teacher for the withdrawal (CU-10, RF-20)",
        description = "Only a monthly student with a fixed slot. One pending request at a time (RN-07).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "The pending request"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: the reason has more than 500 characters",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "withdrawal_already_requested. not_monthly_with_fixed_slot: a drop-in student, or one without a fixed slot. student_inactive. withdrawal_scheduled: the withdrawal is already scheduled (DI-187)",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun request(
        @AuthenticationPrincipal user: SessionUser,
        @RequestBody(required = false) body: WithdrawalReasonRequest?,
    ): WithdrawalRequestResponse = requestWithdrawal.request(user.userId, body?.reason).toResponse()

    @PostMapping("/{requestId}/cancel")
    @Operation(
        operationId = "cancelMyWithdrawalRequest",
        summary = "Take back a pending withdrawal request (CU-10, RF-20)",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The cancelled request"),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request does not exist or is another student's",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request is not pending any more",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun cancel(@AuthenticationPrincipal user: SessionUser, @PathVariable requestId: Long): WithdrawalRequestResponse =
        cancelWithdrawalRequest.cancel(user.userId, requestId).toResponse()

    @GetMapping
    @Operation(
        operationId = "listMyWithdrawalRequests",
        summary = "The student's withdrawal requests, newest first, and whether they can ask for one (CU-10, DI-176)",
    )
    @ApiResponses(ApiResponse(responseCode = "200", description = "The requests"))
    fun list(@AuthenticationPrincipal user: SessionUser): MyWithdrawalRequestsResponse =
        listMyWithdrawalRequests.list(user.userId).toResponse()
}
