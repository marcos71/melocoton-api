package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.makeups.application.GetMakeupRequests
import ar.melocoton.makeups.application.RequestMakeup
import ar.melocoton.makeups.application.ResolveMakeupRequest
import ar.melocoton.shared.domain.SessionUser
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Make-up requests, managed by the lead teacher (RF-47). The role rule is in SecurityConfig. */
@RestController
@RequestMapping("/api/v1/makeup-requests")
@Tag(name = "Make-ups")
@SecurityRequirement(name = "bearerAuth")
class MakeupRequestController(
    private val requestMakeup: RequestMakeup,
    private val resolveMakeupRequest: ResolveMakeupRequest,
    private val getMakeupRequests: GetMakeupRequests,
) {
    @GetMapping("/{id}")
    @Operation(
        operationId = "getMakeupRequest",
        summary = "A request with the places left and the student's payment standing (CU-08)",
        description = "The standing is information: arrears do not block an approval (RN-13).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The request"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun detail(@PathVariable id: Long): MakeupRequestDetailResponse = getMakeupRequests.detail(id).toResponse()

    @GetMapping("/{id}/target-options")
    @Operation(
        operationId = "getMakeupRequestTargetOptions",
        summary = "The lessons the teacher can counter-propose (CU-08, DI-156)",
        description = "Lessons with a free place from today to today plus the make-up horizon, on days the student has no " +
            "other active class. The horizon only bounds this list: a counter-proposal accepts a later valid lesson (DI-146).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The lessons on offer"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request is not pending",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun targetOptions(@PathVariable id: Long): MakeupTargetsResponse = getMakeupRequests.targetOptions(id).toResponse()

    @PostMapping("/{id}/approve")
    @Operation(
        operationId = "approveMakeupRequest",
        summary = "Approve a pending request: books the make-up (CU-08, RF-17)",
        description = "Creates a scheduled make-up booking that takes a place and reserves the month's right. " +
            "The horizon counts from the date of the request (DI-146).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The approved request, with its make-up booking id"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request or its slot does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request is not pending, or it expired. invalid_target. capacity_full: no place left",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun approve(@AuthenticationPrincipal user: SessionUser, @PathVariable id: Long): MakeupRequestResponse =
        resolveMakeupRequest.approve(id, actorId = user.userId).request.toResponse()

    @PostMapping("/{id}/reject")
    @Operation(
        operationId = "rejectMakeupRequest",
        summary = "Reject a pending request with a reason (CU-08, RF-16, DI-153)",
        description = "The absence keeps its make-up right.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The rejected request"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: the reason is missing or longer than 500 characters",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request is not pending, or it expired",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun reject(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable id: Long,
        @RequestBody body: RejectMakeupRequest,
    ): MakeupRequestResponse = resolveMakeupRequest.reject(id, body.reason, actorId = user.userId).toResponse()

    @PostMapping("/{id}/counter-propose")
    @Operation(
        operationId = "counterProposeMakeupRequest",
        summary = "Offer the student another lesson (CU-08, RF-16, RF-57)",
        description = "Takes no place. The proposal expires at the earlier of the response time and the lesson start (RN-19); " +
            "there is no horizon (DI-146). The student gets an email after the commit.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The counter-proposed request"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: a field is missing or malformed",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request or the slot does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request is not pending, or it expired. invalid_target. capacity_full: no place left",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun counterPropose(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable id: Long,
        @RequestBody body: CounterProposeMakeupRequest,
    ): MakeupRequestResponse =
        resolveMakeupRequest.counterPropose(id, body.proposedSlotId, body.proposedDate, actorId = user.userId).toResponse()

    @PostMapping("/{id}/cancel")
    @Operation(
        operationId = "cancelMakeupRequest",
        summary = "The lead teacher cancels a pending request (RF-47)",
        description = "The absence keeps its make-up right.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The cancelled request"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request is not pending, or it already expired",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun cancel(@AuthenticationPrincipal user: SessionUser, @PathVariable id: Long): MakeupRequestResponse =
        requestMakeup.cancelForStudent(id, actorId = user.userId).toResponse()
}
