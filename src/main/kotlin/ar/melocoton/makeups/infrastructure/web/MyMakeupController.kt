package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.makeups.application.CancelMakeup
import ar.melocoton.makeups.application.GetCalendar
import ar.melocoton.makeups.application.GetMakeupEntitlements
import ar.melocoton.makeups.application.GetMakeupRequests
import ar.melocoton.makeups.application.ListMakeupOptions
import ar.melocoton.makeups.application.RequestMakeup
import ar.melocoton.makeups.application.RespondToCounterProposal
import ar.melocoton.shared.domain.SessionUser
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.YearMonth

/** The student's own make-up requests (CU-07, RF-14, RF-47). The role rule is in SecurityConfig; the student is the session user and never sends an id (DI-28). */
@RestController
@RequestMapping("/api/v1/students/me")
@Tag(name = "My make-ups")
@SecurityRequirement(name = "bearerAuth")
class MyMakeupController(
    private val listMakeupOptions: ListMakeupOptions,
    private val requestMakeup: RequestMakeup,
    private val respondToCounterProposal: RespondToCounterProposal,
    private val getMakeupRequests: GetMakeupRequests,
    private val cancelMakeup: CancelMakeup,
    private val getCalendar: GetCalendar,
    private val getMakeupEntitlements: GetMakeupEntitlements,
) {
    @GetMapping("/makeup-candidates")
    @Operation(
        operationId = "getMyMakeupCandidates",
        summary = "The absences and closed lessons the student can still recover (CU-07 step 1, RF-13, RF-14, RF-63)",
        description = "Absences of a fixed booking whose make-up right is not consumed and whose window has not closed, and closed lessons with an available exceptional make-up (RF-63). Empty for a drop-in student.",
    )
    @ApiResponses(ApiResponse(responseCode = "200", description = "The candidates, oldest lesson first"))
    fun candidates(@AuthenticationPrincipal user: SessionUser): List<MakeupCandidateResponse> =
        listMakeupOptions.candidates(user.userId).map { it.toResponse() }

    @GetMapping("/makeup-targets")
    @Operation(
        operationId = "getMyMakeupTargets",
        summary = "The lessons the student can ask to recover an absence in (CU-07 step 2, RN-18, DI-146)",
        description = "Runs the same rules as the request: when the absence cannot be recovered the answer is the same 409. " +
            "Lists lessons with a free place from now to horizonEnd, on days the student has no other active class.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The lessons on offer"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: a field is missing or malformed",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student, or the booking does not exist or is another student's",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "enrollment_type_mismatch: the student is not monthly. student_inactive. absence_not_recoverable: not a recoverable absence, or an exceptional make-up that is reserved or used. absence_too_recent. in_arrears: details is InArrearsDetails (DI-23). absence_expired. entitlement_used. open_request_exists",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun targets(@AuthenticationPrincipal user: SessionUser, @RequestParam originalBookingId: Long): MakeupTargetsResponse =
        listMakeupOptions.targets(user.userId, originalBookingId).toResponse()

    @PostMapping("/makeup-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
        operationId = "requestMyMakeup",
        summary = "Ask to recover an absence in another lesson (CU-07, RF-14, RF-15)",
        description = "Creates a pending request. It takes no place and does not touch the absence until the teacher approves it. " +
            "An open request that already expired does not block a new one (DI-151).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "The pending request"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: a field is missing or malformed",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student, or the booking or the slot does not exist, or the booking is another student's",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "enrollment_type_mismatch: the student is not monthly. student_inactive. absence_not_recoverable: not a recoverable absence, or an exceptional make-up that is reserved or used. absence_too_recent. in_arrears: details is InArrearsDetails (DI-23). absence_expired. entitlement_used. open_request_exists. invalid_target. capacity_full: no place left",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun request(@AuthenticationPrincipal user: SessionUser, @RequestBody request: RequestMakeupRequest): MakeupRequestResponse =
        requestMakeup.request(user.userId, request.originalBookingId, request.targetSlotId, request.targetDate, actorId = user.userId)
            .toResponse()

    @PostMapping("/makeup-requests/{requestId}/cancel")
    @Operation(
        operationId = "cancelMyMakeupRequest",
        summary = "Cancel the student's own pending request (RF-47, DI-144)",
        description = "The absence keeps its make-up right.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The cancelled request"),
        ApiResponse(
            responseCode = "403",
            description = "request_not_owned: the request is another student's",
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
    fun cancel(@AuthenticationPrincipal user: SessionUser, @PathVariable requestId: Long): MakeupRequestResponse =
        requestMakeup.cancelOwn(user.userId, requestId).toResponse()

    @GetMapping("/makeup-requests")
    @Operation(
        operationId = "getMyMakeupRequests",
        summary = "The student's own make-up requests (RF-44, DI-148)",
        description = "Newest first, with the status each one has now: a request that is due shows as cancelled with closeReason EXPIRED (RN-21).",
    )
    @ApiResponses(ApiResponse(responseCode = "200", description = "The requests, newest first"))
    fun requests(@AuthenticationPrincipal user: SessionUser): List<MakeupRequestResponse> =
        getMakeupRequests.listOwn(user.userId).map { it.toResponse() }

    @PostMapping("/makeup-requests/{requestId}/accept")
    @Operation(
        operationId = "acceptMyCounterProposal",
        summary = "Accept the teacher's counter-proposal (CU-08 3c, RF-44, DI-142)",
        description = "Books the proposed lesson even if it filled up meanwhile (DI-142). When the lesson is no longer valid " +
            "(deactivated, already started, or another class that day) the answer is still 200: the request is cancelled " +
            "with closeReason TARGET_UNAVAILABLE and makeupBookingId is null.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The request, approved or cancelled as target_unavailable"),
        ApiResponse(
            responseCode = "403",
            description = "request_not_owned: the request is another student's",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request has no counter-proposal waiting. counter_proposal_expired: the counter-proposal expired",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun accept(@AuthenticationPrincipal user: SessionUser, @PathVariable requestId: Long): MakeupRequestResponse =
        respondToCounterProposal.accept(user.userId, requestId).request.toResponse()

    @PostMapping("/makeup-requests/{requestId}/reject")
    @Operation(
        operationId = "rejectMyCounterProposal",
        summary = "Reject the teacher's counter-proposal (CU-08 3c, RF-44)",
        description = "The absence keeps its make-up right.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The rejected request"),
        ApiResponse(
            responseCode = "403",
            description = "request_not_owned: the request is another student's",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the request does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the request has no counter-proposal waiting. counter_proposal_expired: the counter-proposal expired",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun reject(@AuthenticationPrincipal user: SessionUser, @PathVariable requestId: Long): MakeupRequestResponse =
        respondToCounterProposal.reject(user.userId, requestId).toResponse()

    @PostMapping("/bookings/{bookingId}/cancel")
    @Operation(
        operationId = "cancelMyMakeupBooking",
        summary = "Cancel the student's own scheduled make-up (CU-09, RF-18, RN-08, DI-22)",
        description = "At least 24 hours before the lesson the month's make-up is returned. Less than that answers 409 " +
            "late_cancellation_not_confirmed with details.requiresConfirmation; sending acceptLateCancellation true " +
            "cancels it, the month's make-up is not returned and the absence becomes not recoverable.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The cancelled booking and whether the entitlement was restored"),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the booking does not exist or is another student's",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the booking is not a scheduled make-up. lesson_already_started. " +
                "late_cancellation_not_confirmed: details is LateCancellationDetails (DI-22)",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun cancelBooking(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable bookingId: Long,
        @RequestBody(required = false) request: CancelMakeupRequest?,
    ): CancelledMakeupResponse =
        cancelMakeup.cancelOwn(user.userId, bookingId, request?.acceptLateCancellation ?: false).toResponse()

    @GetMapping("/calendar")
    @Operation(
        operationId = "getMyCalendar",
        summary = "The student's bookings of a month (CU-06, RF-12)",
        description = "By date and start time, each with the status it has now (RN-21). A recoverable absence carries its requestDeadline.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The bookings of the month"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: month is missing or is not YYYY-MM",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun calendar(
        @AuthenticationPrincipal user: SessionUser,
        @RequestParam @DateTimeFormat(pattern = "yyyy-MM") @Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-11") month: YearMonth,
    ): CalendarResponse = getCalendar.month(user.userId, month).toResponse()

    @GetMapping("/makeup-entitlements")
    @Operation(
        operationId = "getMyMakeupEntitlements",
        summary = "The state of each month's make-up entitlement (RF-13, RN-01, DI-147)",
        description = "The current month and the 3 previous ones, newest first. Empty for a drop-in student.",
    )
    @ApiResponses(ApiResponse(responseCode = "200", description = "One entry per month"))
    fun entitlements(@AuthenticationPrincipal user: SessionUser): List<MakeupEntitlementResponse> =
        getMakeupEntitlements.entitlements(user.userId).map { it.toResponse() }
}
