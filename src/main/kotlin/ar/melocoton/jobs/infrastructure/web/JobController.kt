package ar.melocoton.jobs.infrastructure.web

import ar.melocoton.jobs.application.CloseAttendance
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.slf4j.LoggerFactory
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

private const val CLOSE_ATTENDANCE = "close-attendance"

/** The scheduled jobs, called by the timer with the service token (D-55). The rule is in ServiceTokenSecurityConfig. */
@RestController
@RequestMapping("/api/v1/jobs")
@Tag(name = "Jobs")
@SecurityRequirement(name = "serviceToken")
class JobController(private val closeAttendance: CloseAttendance) {

    private val log = LoggerFactory.getLogger(javaClass)

    @PostMapping("/$CLOSE_ATTENDANCE")
    @Operation(
        operationId = "closeAttendance",
        summary = "Close the attendance of the lessons whose day is over (CU-18, RF-59, RN-21)",
        description = "Every scheduled booking with a lesson date on or before the last closed day (today from " +
            "23:59, yesterday before) becomes unrecorded. Idempotent: a second run changes nothing.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The run finished; affected is the number of bookings it closed"),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated: the service token is missing or wrong",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy; the timer runs it again",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun closeAttendance(): JobRunResponse {
        val result = closeAttendance.close()
        // After the use case, so after the commit: the line only says a run that really happened (RNF-18).
        log.info("job={} affected={} ranAt={}", CLOSE_ATTENDANCE, result.affected, result.ranAt)
        return result.toResponse(CLOSE_ATTENDANCE)
    }
}
