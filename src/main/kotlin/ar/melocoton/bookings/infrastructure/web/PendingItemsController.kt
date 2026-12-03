package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.application.ListPendingItems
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

/** The Pendientes screen for both teachers (DI-94). Secured in SecurityConfig. */
@RestController
@RequestMapping("/api/v1/pending-items")
@Tag(name = "Bookings")
@SecurityRequirement(name = "bearerAuth")
class PendingItemsController(private val listPendingItems: ListPendingItems) {

    @GetMapping
    @Operation(
        operationId = "listPendingItems",
        summary = "Pending items: bookings without recorded attendance (DI-94, DI-95)",
        description = "The lessons of the last 30 days whose attendance was never recorded, newest first, with " +
            "the total for the Pendientes badge. Both teachers get the students' phone (D-29). The lead teacher also gets " +
            "the make-up requests waiting for her answer, soonest lesson first (DI-140, DI-154); the group is empty for the assistant teacher.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The pending items"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead and the assistant teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun list(@AuthenticationPrincipal user: SessionUser): PendingItemsResponse = listPendingItems.list(user.role).toResponse()
}
