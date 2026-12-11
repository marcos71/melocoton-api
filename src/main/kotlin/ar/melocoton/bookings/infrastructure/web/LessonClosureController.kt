package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.application.CloseLesson
import ar.melocoton.bookings.application.GetLessonClosureImpact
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
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

/** The lead teacher closes a lesson, a slot on a date (CU-19, RF-51). Under `/slots`, so the role rule is in SecurityConfig (DI-34). */
@RestController
@RequestMapping("/api/v1/slots/{slotId}/lessons/{lessonDate}")
@Tag(name = "Bookings")
@SecurityRequirement(name = "bearerAuth")
class LessonClosureController(
    private val getLessonClosureImpact: GetLessonClosureImpact,
    private val closeLesson: CloseLesson,
) {

    @GetMapping("/closure-impact")
    @Operation(
        operationId = "getLessonClosureImpact",
        summary = "What closing the lesson would do (CU-19 2, RF-51)",
        description = "The scheduled fixed and make-up bookings, the open requests for the lesson, and the drop-in students with their " +
            "phones to warn them. It is a preview: the close decides again under its locks. A lesson that cannot be closed has no preview.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The impact"),
        ApiResponse(
            responseCode = "400",
            description = "invalid_lesson_date: the date is not on the slot's weekday or is after the end of the rolling window",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the slot does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "lesson_already_started, lesson_already_closed, status_conflict: the slot is inactive",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun closureImpact(
        @PathVariable slotId: Long,
        @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) lessonDate: LocalDate,
    ): LessonClosureImpactResponse = getLessonClosureImpact.get(slotId, lessonDate).toResponse()

    @PostMapping("/close")
    @Operation(
        operationId = "closeLesson",
        summary = "Close a lesson (CU-19, RF-51, RN-17, D-47, D-48)",
        description = "In one transaction: every scheduled booking of the lesson is cancelled by workshop closure, approved make-ups are " +
            "returned (the original absence stays recoverable), open requests for the lesson are cancelled, and the drop-in students to " +
            "warn are returned. It cannot be undone.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The closure and what it cancelled"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: the reason is blank or too long. invalid_lesson_date: the date is not on the slot's " +
                "weekday or is after the end of the rolling window",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the slot does not exist",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "lesson_already_started, lesson_already_closed, status_conflict: the slot is inactive",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun close(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable slotId: Long,
        @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) lessonDate: LocalDate,
        @RequestBody request: CloseLessonRequest,
    ): CloseLessonResponse = closeLesson.close(slotId, lessonDate, request.reason, user.userId).toResponse()
}
