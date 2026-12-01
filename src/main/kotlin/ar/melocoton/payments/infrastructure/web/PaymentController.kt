package ar.melocoton.payments.infrastructure.web

import ar.melocoton.payments.application.ListPayments
import ar.melocoton.payments.application.RecordPayment
import ar.melocoton.payments.application.port.PaymentFilter
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.shared.domain.SessionUser
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.YearMonth

/** Payments (CU-16, CU-17). The role rule is in SecurityConfig: only the lead teacher (D-29, CP-22). */
@RestController
@RequestMapping("/api/v1/payments")
@Tag(name = "Payments")
@SecurityRequirement(name = "bearerAuth")
class PaymentController(
    private val recordPayment: RecordPayment,
    private val listPayments: ListPayments,
) {

    @PostMapping("/preview")
    @Operation(
        operationId = "previewPayment",
        summary = "Summary and warnings of a payment, without saving anything (CU-16 steps 3 and 4a, DI-22)",
        description = "Runs the same rules as recording. A possible duplicate comes back as a warning, not as an error.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The summary and the warnings"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: missing or wrong data, or a paidOn after today. future_period. " +
                "period_not_payable. booking_not_payable",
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
        ApiResponse(
            responseCode = "409",
            description = "student_inactive",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun preview(@RequestBody request: PaymentPreviewRequest): PaymentPreviewResponse =
        recordPayment.preview(request.toDomain()).toResponse()

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(
        operationId = "recordPayment",
        summary = "Record a payment (CU-16, RN-06, D-49)",
        description = "A payment is final: it cannot be edited or deleted. When there is already a payment of the same " +
            "month or class, the answer is 409 possible_duplicate with the existing payment in details; send it again " +
            "with confirmDuplicate true to record another (CU-16 3a). The response has the standing of the student " +
            "after the payment, or the prepayment status of the class.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "201", description = "The recorded payment and its effect"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: missing or wrong data, or a paidOn after today. future_period. " +
                "period_not_payable. booking_not_payable",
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
        ApiResponse(
            responseCode = "409",
            description = "student_inactive. possible_duplicate: details is PossibleDuplicateDetails (DI-114)",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun record(@AuthenticationPrincipal user: SessionUser, @RequestBody request: RecordPaymentRequest): RecordedPaymentResponse =
        recordPayment.record(request.toDomain(), request.confirmDuplicate, recordedBy = user.userId).toResponse()

    @GetMapping
    @Operation(
        operationId = "listPayments",
        summary = "The payments, newest first (CU-17 2a, DI-115)",
        description = "studentId, concept and period narrow the list when sent. period is a month and matches monthly fees only. " +
            "Paged with a cursor: send the nextCursor of a page to get the next one; it is null on the last page.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The payments"),
        ApiResponse(
            responseCode = "400",
            description = "validation_error: a filter is malformed, the cursor is not valid or limit is not between 1 and 100",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "403",
            description = "role_not_allowed: only the lead teacher",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun list(
        @RequestParam(required = false) studentId: Long?,
        @RequestParam(required = false) concept: PaymentConcept?,
        @Parameter(schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-11"))
        @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") period: YearMonth?,
        @Parameter(description = "The nextCursor of the previous page; omit for the first page")
        @RequestParam(required = false) cursor: String?,
        @Parameter(schema = Schema(type = "integer", minimum = "1", maximum = "$MAX_PAGE_SIZE", defaultValue = DEFAULT_PAGE_SIZE_TEXT))
        @RequestParam(required = false) limit: Int?,
    ): PaymentPageResponse =
        listPayments.list(PaymentFilter(studentId, concept, period), cursor?.toPaymentCursor(), limit.toPageSize()).toResponse()
}
