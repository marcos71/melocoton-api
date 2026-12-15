package ar.melocoton.assistant.infrastructure.web

import ar.melocoton.assistant.application.GetAssistantUsage
import ar.melocoton.assistant.application.GetSeedIdeas
import ar.melocoton.assistant.application.RequestIdeas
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
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * The idea assistant (CU-IA1, RF-65 to RF-70). The role rules are in SecurityConfig; the student is the session
 * user and never sends an id (DI-28).
 */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "Assistant")
@SecurityRequirement(name = "bearerAuth")
class AssistantController(
    private val requestIdeas: RequestIdeas,
    private val getAssistantUsage: GetAssistantUsage,
    private val getSeedIdeas: GetSeedIdeas,
) {

    @PostMapping("/students/me/assistant/ideas")
    @Operation(
        operationId = "requestIdeas",
        summary = "Ask the assistant for piece ideas (CU-IA1, RF-65 to RF-69)",
        description = "Answers 200 with the seed ideas and a degradationReason when the model cannot answer " +
            "(PROVIDER_UNAVAILABLE) or the month's budget is spent (MONTHLY_BUDGET_EXHAUSTED). It can take up to about 26 seconds.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The ideas, from the model (source AI) or the seed list (source SEED)"),
        ApiResponse(
            responseCode = "400",
            description = "invalid_query: the text is longer than 300 characters or the count is not between 1 and 5",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "forbidden: only a student asks the assistant",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "query_in_progress: the student already has a query being answered. student_inactive",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "429",
            description = "monthly_limit_reached: details is AssistantLimitDetails (DI-23); the rejection is recorded. too_many_requests: more than 60 requests in a minute from the same user",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun requestIdeas(@AuthenticationPrincipal user: SessionUser, @RequestBody body: IdeasRequest): IdeasResponse =
        requestIdeas.request(user.userId, body.query, body.count).toResponse()

    @GetMapping("/students/me/assistant/usage")
    @Operation(operationId = "getAssistantUsage", summary = "The student's use of the assistant this month (RF-68)")
    @ApiResponses(ApiResponse(responseCode = "200", description = "Queries used, the limit, the renewal day and whether the assistant can answer"))
    fun usage(@AuthenticationPrincipal user: SessionUser): AssistantUsageResponse = getAssistantUsage.get(user.userId).toResponse()

    @GetMapping("/assistant/seed-ideas")
    @Operation(operationId = "getSeedIdeas", summary = "The fixed seed ideas, for inspiration (RF-70)")
    @ApiResponses(ApiResponse(responseCode = "200", description = "The 20 seed ideas"))
    fun seedIdeas(): SeedIdeasResponse = getSeedIdeas.get().toSeedResponse()
}
