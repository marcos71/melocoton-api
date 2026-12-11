package ar.melocoton.students.infrastructure.web

import ar.melocoton.shared.domain.SessionUser
import ar.melocoton.students.application.GetMyHome
import ar.melocoton.students.application.GetMyProfile
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** The student's own home and profile (CU-21, RF-55). The student is the session user and never sends an id (DI-28). */
@RestController
@RequestMapping("/api/v1/students/me")
@Tag(name = "My home")
@SecurityRequirement(name = "bearerAuth")
class MyHomeController(
    private val getMyHome: GetMyHome,
    private val getMyProfile: GetMyProfile,
) {

    @GetMapping("/home")
    @Operation(
        operationId = "getMyHome",
        summary = "The home: next lesson, pieces by status and payment standing (CU-21 1-2, 2a; RF-55; DI-203)",
        description = "The next lesson is the student's next scheduled booking that has not started, of any type (DI-221).",
    )
    @ApiResponses(ApiResponse(responseCode = "200", description = "The home"))
    fun home(@AuthenticationPrincipal user: SessionUser): StudentHomeResponse = getMyHome.get(user.userId).toResponse()

    @GetMapping
    @Operation(
        operationId = "getMyProfile",
        summary = "The student's own data (CU-21 step 4; D-33)",
    )
    @ApiResponses(ApiResponse(responseCode = "200", description = "Name, email, phone, enrollment type and fixed slot"))
    fun profile(@AuthenticationPrincipal user: SessionUser): MyProfileResponse = getMyProfile.get(user.userId).toMyProfileResponse()
}
