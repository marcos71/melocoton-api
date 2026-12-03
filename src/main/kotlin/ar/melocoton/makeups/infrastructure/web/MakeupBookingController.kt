package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.makeups.application.CancelMakeup
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The lead teacher cancels a student's make-up (CU-09, RF-19). The role rule is in SecurityConfig. */
@RestController
@RequestMapping("/api/v1/bookings")
@Tag(name = "Make-up bookings")
@SecurityRequirement(name = "bearerAuth")
class MakeupBookingController(private val cancelMakeup: CancelMakeup) {

    @PostMapping("/{id}/cancel")
    @Operation(
        operationId = "cancelMakeupBooking",
        summary = "The lead teacher cancels a scheduled make-up (CU-09, RF-19, RN-08, DI-22)",
        description = "Same rule as the student's: less than 24 hours before the lesson needs acceptLateCancellation, " +
            "and then the month's make-up is not returned.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The cancelled booking and whether the entitlement was restored"),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the booking does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the booking is not a scheduled make-up. lesson_already_started. " +
                "late_cancellation_not_confirmed: details is LateCancellationDetails (DI-22)",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun cancel(@PathVariable id: Long, @RequestBody(required = false) request: CancelMakeupRequest?): CancelledMakeupResponse =
        cancelMakeup.cancelAsTeacher(id, request?.acceptLateCancellation ?: false).toResponse()
}
