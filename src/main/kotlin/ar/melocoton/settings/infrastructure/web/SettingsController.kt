package ar.melocoton.settings.infrastructure.web

import ar.melocoton.settings.application.GetSettings
import ar.melocoton.settings.application.UpdateSettings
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
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The workshop parameters, for the lead teacher only (CU-20, RF-54). The role rule is in SecurityConfig. */
@RestController
@RequestMapping("/api/v1/settings")
@Tag(name = "Settings")
@SecurityRequirement(name = "bearerAuth")
class SettingsController(
    private val getSettings: GetSettings,
    private val updateSettings: UpdateSettings,
) {

    @GetMapping
    @Operation(operationId = "getSettings", summary = "The workshop parameters now in force (CU-20, RF-54)")
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The four parameters and the fixed time zone"),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun get(): SettingsResponse = getSettings.get().toResponse()

    @PatchMapping
    @Operation(
        operationId = "updateSettings",
        summary = "Change workshop parameters (CU-20, RF-54, DI-196)",
        description = "At least one parameter. A change applies going forward: nothing already created is recalculated. " +
            "Each value that really changes is recorded with the previous value, the date and the user; " +
            "sending the current value changes and records nothing. The time zone cannot be edited (D-18).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The parameters now in force"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: nothing to change, a value out of range, or a field that cannot be edited",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun update(@AuthenticationPrincipal user: SessionUser, @RequestBody body: UpdateSettingsRequest): SettingsResponse =
        updateSettings.update(body.toDomain(), user.userId).toResponse()
}
