package ar.melocoton.students.infrastructure.web

import ar.melocoton.shared.domain.SessionUser
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import ar.melocoton.students.application.ChangeEnrollmentType
import ar.melocoton.students.application.CreateStudent
import ar.melocoton.students.application.GetEnrollmentChangeImpact
import ar.melocoton.students.application.GetStudent
import ar.melocoton.students.application.ListStudentDirectory
import ar.melocoton.students.application.ListStudents
import ar.melocoton.students.application.ReactivateStudent
import ar.melocoton.students.application.UpdateStudent
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.StudentChange
import ar.melocoton.students.domain.StudentFilter
import ar.melocoton.students.domain.StudentStatusFilter
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/** Students, managed by the lead teacher only (CU-02, RF-04, RF-05, DI-46). The role rule is in SecurityConfig (DI-34). */
@RestController
@RequestMapping("/api/v1/students")
@Tag(name = "Students")
@SecurityRequirement(name = "bearerAuth")
class StudentController(
    private val createStudent: CreateStudent,
    private val listStudents: ListStudents,
    private val listStudentDirectory: ListStudentDirectory,
    private val getStudent: GetStudent,
    private val updateStudent: UpdateStudent,
    private val reactivateStudent: ReactivateStudent,
    private val getEnrollmentChangeImpact: GetEnrollmentChangeImpact,
    private val changeEnrollmentType: ChangeEnrollmentType,
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
        operationId = "createStudent",
        summary = "Register a student; they get an email to define their password (CU-02, RF-04, RF-05, DI-46)",
        description = "Name, email, phone and enrollment type are required. A MONTHLY student starts on " +
            "monthlyStartDate, or today when it is not sent, between the first day of the current month and one " +
            "month after today (DI-58); a DROP_IN student must not send it. " +
            "The email must not belong to any other account.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "The student, created and invited"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: a field is missing or blank, the name has more than 80 characters, the email is malformed, or a DROP_IN student sends a start date. " +
                "invalid_monthly_start_date: the start date is before the first day of the current month or more than one month ahead",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "email_already_used: details is EmailAlreadyUsedDetails, with the studentId and studentName, when the account is a student's (DI-59)",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun create(@Valid @RequestBody request: CreateStudentRequest): StudentProfileResponse =
        createStudent.create(
            request.name, request.email, request.phone, request.enrollmentType, request.monthlyStartDate,
        ).toResponse()

    @GetMapping
    @Operation(
        operationId = "listStudents",
        summary = "List students ordered by name (CU-02, RF-05)",
        description = "status defaults to ACTIVE. enrollmentType and slotId (the fixed slot) narrow the list when sent.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The students"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: a filter has an invalid value",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun list(
        @RequestParam(defaultValue = "ACTIVE") status: StudentStatusFilter,
        @RequestParam(required = false) enrollmentType: EnrollmentType?,
        @RequestParam(required = false) slotId: Long?,
    ): List<StudentItemResponse> =
        listStudents.list(StudentFilter(status, enrollmentType, slotId)).map { it.toResponse() }

    @GetMapping("/directory")
    @Operation(
        operationId = "listStudentDirectory",
        summary = "The students' name and phone, for the lead and the assistant teacher (RF-24, RF-62, D-29, DI-76)",
        description = "Only id, name, phone and active. status defaults to ACTIVE; ALL includes inactive students.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The students, ordered by name"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: status has an invalid value",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead and the assistant teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun directory(
        @RequestParam(defaultValue = "ACTIVE") status: StudentStatusFilter,
    ): List<StudentDirectoryEntryResponse> = listStudentDirectory.list(status).map { it.toResponse() }

    @GetMapping("/{id}")
    @Operation(
        operationId = "getStudent",
        summary = "A student's profile with the payment standing of a monthly student (CU-02, DI-46, RN-12)",
        description = "paymentStanding and owedMonths are null and empty only when the student has no monthly span at all; an inactive or drop-in student with closed spans keeps the debt of those spans (DI-111, DI-174).",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The student"),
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
    fun get(@PathVariable id: Long): StudentProfileResponse = getStudent.get(id).toResponse()

    @PatchMapping("/{id}")
    @Operation(
        operationId = "updateStudent",
        summary = "Edit a student's name and phone (CU-02, DI-46)",
        description = "At least one of name and phone. The email, the modality and the start date cannot be edited here.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The student, updated"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: nothing to change, a blank value, a name with more than 80 characters, or a field that cannot be edited",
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
    fun update(@PathVariable id: Long, @RequestBody request: UpdateStudentRequest): StudentProfileResponse =
        updateStudent.update(id, StudentChange(request.name, request.phone)).toResponse()

    @PostMapping("/{id}/reactivate")
    @Operation(
        operationId = "reactivateStudent",
        summary = "Reactivate an inactive student as MONTHLY or DROP_IN (CU-02 M3, RF-46, DI-68, DI-110)",
        description = "There is no debt check: the student keeps what they owe, and the debt of their closed spans blocks the fixed slot and drop-in bookings until paid. " +
            "A MONTHLY student starts today and has no fixed slot.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The student, active again"),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the student is already active",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun reactivate(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable id: Long,
        @RequestBody request: EnrollmentTypeRequest,
    ): StudentProfileResponse = reactivateStudent.reactivate(id, request.enrollmentType, user.userId).toResponse()

    @GetMapping("/{id}/enrollment-change-impact")
    @Operation(
        operationId = "getEnrollmentChangeImpact",
        summary = "What changing the enrollment type would do (CU-02 M1, RF-05, D-26, DI-136)",
        description = "To DROP_IN: the fixed slot, the future fixed and make-up bookings and the open request. To MONTHLY: the future drop-in bookings with their prepayment.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The impact"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: to is missing or invalid",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the student already has that type. student_inactive. withdrawal_scheduled (DI-187)",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun enrollmentChangeImpact(@PathVariable id: Long, @RequestParam to: EnrollmentType): EnrollmentChangeImpactResponse =
        getEnrollmentChangeImpact.get(id, to).toResponse()

    @PostMapping("/{id}/change-enrollment-type")
    @Operation(
        operationId = "changeEnrollmentType",
        summary = "Change a student's enrollment type (CU-02 M1, RF-05, D-26, DI-136)",
        description = "To DROP_IN: the fixed slot goes, future fixed and make-up bookings are cancelled with the entitlement returned and the open request closes. " +
            "To MONTHLY: future drop-in bookings are cancelled; payments stay. A MONTHLY student starts today.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The student and what was cancelled"),
        ApiResponse(
            responseCode = "404",
            description = "not_found: the id is not a student",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "409",
            description = "status_conflict: the student already has that type. student_inactive. withdrawal_scheduled (DI-187)",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun changeEnrollmentType(
        @AuthenticationPrincipal user: SessionUser,
        @PathVariable id: Long,
        @RequestBody request: EnrollmentTypeRequest,
    ): EnrollmentChangeResponse = changeEnrollmentType.change(id, request.enrollmentType, user.userId).toResponse()
}
