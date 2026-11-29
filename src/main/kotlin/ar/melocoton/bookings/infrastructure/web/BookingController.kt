package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.application.RecordAttendance
import ar.melocoton.bookings.application.RecordLateAttendance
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
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The attendance of a booking, recorded by the lead and the assistant teacher (CU-18, RF-49, DI-49).
 * The role rule is in SecurityConfig.
 */
@RestController
@RequestMapping("/api/v1/bookings")
@Tag(name = "Bookings")
@SecurityRequirement(name = "bearerAuth")
class BookingController(
    private val recordAttendance: RecordAttendance,
    private val recordLateAttendance: RecordLateAttendance,
) {

    @PostMapping("/{id}/record-attendance")
    @Operation(
        operationId = "recordAttendance",
        summary = "Mark or correct the attendance of a booking (CU-18, RF-49, D-02, D-12, D-15)",
        description = "Only on the day of the lesson, until 23:59. Presente only once the lesson has started. " +
            "Ausente on a fixed booking leaves it recoverable; on a drop-in or make-up it is final. " +
            "Sending the mark the booking already has changes nothing.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The booking with its new status"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: status is missing or is not PRESENT or ABSENT",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: students cannot record attendance",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the booking does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "attendance_not_started: Presente before the lesson starts. " +
                "attendance_window_closed: not the day of the lesson, or after 23:59. " +
                "attendance_correction_blocked: the attendance of a make-up cannot be corrected. " +
                "status_conflict: the booking is cancelled or unrecorded. " +
                "capacity_full: correcting a drop-in to Presente in a full lesson",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun recordAttendance(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable id: Long,
        @RequestBody request: RecordAttendanceRequest,
    ): AttendanceResponse = recordAttendance.record(id, request.status, actorId = user.userId).toAttendanceResponse()

    @PostMapping("/{id}/late-attendance")
    @Operation(
        operationId = "recordLateAttendance",
        summary = "Record the attendance of an unrecorded booking afterwards (DI-106)",
        description = "Only for a booking that is unrecorded (persisted, or after 23:59 of its day, DI-97) with a " +
            "lesson in the last 30 days. One mark, final: it cannot be corrected. Ausente on a fixed " +
            "booking leaves it recoverable, as on the day of the lesson.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The booking with its new status"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: status is missing or is not PRESENT or ABSENT",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: students cannot record attendance",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the booking does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "late_attendance_window_closed: the lesson is older than 30 days. " +
                "status_conflict: the booking is not unrecorded (already marked, cancelled, or its day has not closed yet). " +
                "attendance_correction_blocked: make-up bookings, not supported yet",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun recordLateAttendance(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable id: Long,
        @RequestBody request: RecordAttendanceRequest,
    ): AttendanceResponse = recordLateAttendance.record(id, request.status, actorId = user.userId).toAttendanceResponse()
}
