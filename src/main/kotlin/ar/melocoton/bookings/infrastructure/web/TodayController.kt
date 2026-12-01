package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.application.GetTodayView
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
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The Hoy screen for both teachers (CU-05). Secured in SecurityConfig. */
@RestController
@RequestMapping("/api/v1/today")
@Tag(name = "Bookings")
@SecurityRequirement(name = "bearerAuth")
class TodayController(private val getTodayView: GetTodayView) {

    @GetMapping
    @Operation(
        operationId = "getToday",
        summary = "Today's lessons with their bookings and pieces (CU-05, RF-41, RF-42, RF-43)",
        description = "Every active slot of today's weekday with its bookings by student name, the attendance " +
            "marks each one still allows and the students' active pieces. With no lesson today, nextLesson " +
            "is the next one. Both teachers get the students' phone (D-29). " +
            "Only the lead teacher gets paymentStanding, and only for monthly students (D-29, DI-93).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The Hoy screen"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead and the assistant teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun get(@AuthenticationPrincipal user: SessionUser): TodayResponse = getTodayView.view(user.role).toResponse()
}
