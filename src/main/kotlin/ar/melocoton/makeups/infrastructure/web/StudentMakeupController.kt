package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.makeups.application.GetCalendar
import ar.melocoton.makeups.application.GetMakeupEntitlements
import ar.melocoton.makeups.application.ListMakeupOptions
import ar.melocoton.makeups.application.RequestMakeup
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

/**
 * The make-up requests of one student, made by the lead teacher on their behalf (CU-07, RF-14). The role rule is in
 * SecurityConfig: everything under /students that is not /me is the lead teacher's (DI-34).
 */
@RestController
@RequestMapping("/api/v1/students/{id}")
@Tag(name = "Make-ups")
@SecurityRequirement(name = "bearerAuth")
class StudentMakeupController(
    private val listMakeupOptions: ListMakeupOptions,
    private val requestMakeup: RequestMakeup,
    private val getCalendar: GetCalendar,
    private val getMakeupEntitlements: GetMakeupEntitlements,
) {
    @GetMapping("/makeup-candidates")
    @Operation(
        operationId = "getStudentMakeupCandidates",
        summary = "The absences and closed lessons a student can still recover (CU-07 step 1, RF-13, RF-14, RF-63)",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The candidates, oldest lesson first"),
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
    fun candidates(@PathVariable id: Long): List<MakeupCandidateResponse> =
        listMakeupOptions.candidates(id).map { it.toResponse() }

    @GetMapping("/makeup-targets")
    @Operation(
        operationId = "getStudentMakeupTargets",
        summary = "The lessons a student can recover an absence in (CU-07 step 2, RN-18, DI-146)",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The lessons on offer"),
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
            description = "not_found: the id is not a student, or the booking or the slot does not exist, or the booking is another student's",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "enrollment_type_mismatch: the student is not monthly. student_inactive. absence_not_recoverable: not a recoverable absence, or an exceptional make-up that is reserved or used. absence_too_recent. in_arrears: details is InArrearsDetails (DI-23). absence_expired. entitlement_used. open_request_exists",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun targets(@PathVariable id: Long, @RequestParam originalBookingId: Long): MakeupTargetsResponse =
        listMakeupOptions.targets(id, originalBookingId).toResponse()

    @PostMapping("/makeup-requests")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
        operationId = "requestStudentMakeup",
        summary = "Request a make-up on behalf of a student (CU-07, RF-14)",
        description = "The same rules as the student's own request; the request records the teacher as its author.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "The pending request"),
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
            description = "not_found: the id is not a student, or the booking or the slot does not exist, or the booking is another student's",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "enrollment_type_mismatch: the student is not monthly. student_inactive. absence_not_recoverable: not a recoverable absence, or an exceptional make-up that is reserved or used. absence_too_recent. in_arrears: details is InArrearsDetails (DI-23). absence_expired. entitlement_used. open_request_exists. invalid_target. capacity_full: no place left",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun request(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable id: Long,
        @RequestBody request: RequestMakeupRequest,
    ): MakeupRequestResponse =
        requestMakeup.request(id, request.originalBookingId, request.targetSlotId, request.targetDate, actorId = user.userId)
            .toResponse()

    @GetMapping("/calendar")
    @Operation(
        operationId = "getStudentCalendar",
        summary = "A student's bookings of a month (CU-06, RF-12)",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The bookings of the month"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: month is missing or is not YYYY-MM",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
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
    fun calendar(
        @PathVariable id: Long,
        @RequestParam @DateTimeFormat(pattern = "yyyy-MM") @Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-11") month: YearMonth,
    ): CalendarResponse = getCalendar.month(id, month).toResponse()

    @GetMapping("/makeup-entitlements")
    @Operation(
        operationId = "getStudentMakeupEntitlements",
        summary = "The state of a student's monthly make-up entitlements (RF-13, RN-01, DI-147)",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "One entry per month, newest first"),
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
    fun entitlements(@PathVariable id: Long): List<MakeupEntitlementResponse> =
        getMakeupEntitlements.entitlements(id).map { it.toResponse() }
}
