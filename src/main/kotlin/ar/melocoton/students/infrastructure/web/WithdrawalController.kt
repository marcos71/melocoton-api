package ar.melocoton.students.infrastructure.web

import ar.melocoton.shared.domain.SessionUser
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import ar.melocoton.students.application.CancelScheduledWithdrawal
import ar.melocoton.students.application.GetWithdrawalImpact
import ar.melocoton.students.application.GetWithdrawalRequest
import ar.melocoton.students.application.WithdrawStudent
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

/** Withdrawing students, by the lead teacher only (CU-11, RF-21, RF-22). The role rule is in SecurityConfig. */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Withdrawals")
@SecurityRequirement(name = "bearerAuth")
class WithdrawalController(
    private val getWithdrawalImpact: GetWithdrawalImpact,
    private val withdrawStudent: WithdrawStudent,
    private val getWithdrawalRequest: GetWithdrawalRequest,
    private val cancelScheduledWithdrawal: CancelScheduledWithdrawal,
) {

    @GetMapping("/students/{id}/withdrawal-impact")
    @Operation(
        operationId = "getWithdrawalImpact",
        summary = "What withdrawing the student would do (CU-11 steps 2a to 2c)",
        description = "Future bookings by type, the open make-up request, the unfinished pieces, the owed months and whether the current month is paid. " +
            "The bookings and the request listed are what the withdrawal cancels; when it would be scheduled (effectiveDate), " +
            "the lessons before that date are in keptBookings and keptMakeupRequest (DI-187, DI-189).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The impact"),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the student is already inactive; withdrawal_scheduled: the withdrawal is already scheduled",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun impact(@PathVariable id: Long): WithdrawalImpactResponse = getWithdrawalImpact.get(id).toResponse()

    @PostMapping("/students/{id}/withdraw")
    @Operation(
        operationId = "withdrawStudent",
        summary = "Withdraw a student without a request (CU-11 variant b, RF-21, RN-09)",
        description = "The student becomes inactive and loses the fixed slot; future bookings are cancelled with the entitlement returned. " +
            "A pending request of the student is applied too. A monthly student whose current month is paid is not withdrawn now: " +
            "the withdrawal is scheduled for the 1st of next month (effectiveDate) and only what is on or after that date is cancelled (DI-187).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The student and what was cancelled"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: the reason has more than 500 characters",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the student is already inactive; withdrawal_scheduled: the withdrawal is already scheduled",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun withdraw(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable id: Long,
        @RequestBody(required = false) body: WithdrawalReasonRequest?,
    ): WithdrawalResultResponse = withdrawStudent.withdraw(id, body?.reason, user.userId).toResponse()

    @PostMapping("/students/{id}/scheduled-withdrawal/cancel")
    @Operation(
        operationId = "cancelScheduledWithdrawal",
        summary = "Undo a scheduled withdrawal (RF-21, DI-187)",
        description = "The student keeps being active and the fixed bookings the scheduling cancelled are generated again. " +
            "Make-up bookings and requests it cancelled are not restored.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The student as it is now"),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the student has no scheduled withdrawal (or the job applied it first)",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun cancelScheduled(@AuthenticationPrincipal user: SessionUser, @PathVariable id: Long): StudentProfileResponse =
        cancelScheduledWithdrawal.cancel(id, user.userId).toResponse()

    @GetMapping("/withdrawal-requests/{id}")
    @Operation(
        operationId = "getWithdrawalRequest",
        summary = "A withdrawal request with its student; the impact comes only while it is pending (CU-11 variant a)",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The request"),
        ApiResponse(
            responseCode = "404",
            description = "not_found",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun request(@PathVariable id: Long): WithdrawalRequestDetailResponse = getWithdrawalRequest.get(id).toResponse()

    @PostMapping("/withdrawal-requests/{id}/apply")
    @Operation(
        operationId = "applyWithdrawalRequest",
        summary = "Apply a pending withdrawal request (CU-11 variant a, RF-21)",
        description = "Same effect as the direct withdrawal: immediate, or scheduled for the 1st of next month when the current month is paid (DI-187).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The applied request and what was cancelled"),
        ApiResponse(
            responseCode = "404",
            description = "not_found",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request is not pending any more; withdrawal_scheduled: the student's withdrawal is already scheduled",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun apply(@AuthenticationPrincipal user: SessionUser, @PathVariable id: Long): AppliedWithdrawalResponse =
        withdrawStudent.applyRequest(id, user.userId).toAppliedResponse()
}
