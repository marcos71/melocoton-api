package ar.melocoton.payments.infrastructure.web

import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.payments.application.PaymentPreview
import ar.melocoton.payments.application.PaymentSummary
import ar.melocoton.payments.application.RecordedPayment
import ar.melocoton.payments.application.port.PaymentCursor
import ar.melocoton.payments.application.port.PaymentListItem
import ar.melocoton.payments.application.port.PaymentPage
import ar.melocoton.payments.domain.InvalidPayment
import ar.melocoton.payments.domain.Payment
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import ar.melocoton.payments.domain.PaymentRequest
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.payments.domain.PaymentWarning
import ar.melocoton.payments.domain.PossibleDuplicateDetails
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.util.Base64

private const val INSTANT_DESCRIPTION = "ISO-8601 instant in UTC"
private const val MONTH_PATTERN = "^\\d{4}-\\d{2}$"
private const val MONTH_EXAMPLE = "2026-11"
private const val DEFAULT_PAGE_SIZE = 50
internal const val MAX_PAGE_SIZE = 100
internal const val DEFAULT_PAGE_SIZE_TEXT = "50"
private const val CURSOR_SEPARATOR = "|"
private const val INVALID_CURSOR_MESSAGE = "No pudimos cargar más pagos. Volvé a cargar la lista."

/** Opaque cursor for the client: base64url (no padding) of "<paidOn>|<id>" (DI-115). */
fun PaymentCursor.toToken(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString("$paidOn$CURSOR_SEPARATOR$id".toByteArray())

/** Throws [InvalidPayment] (validation_error) for anything this API did not issue. */
fun String.toPaymentCursor(): PaymentCursor = try {
    val parts = String(Base64.getUrlDecoder().decode(this)).split(CURSOR_SEPARATOR)
    require(parts.size == 2)
    val id = parts[1].toLong()
    require(id > 0)
    PaymentCursor(LocalDate.parse(parts[0]), id)
} catch (e: IllegalArgumentException) {
    throw InvalidPayment(INVALID_CURSOR_MESSAGE)
} catch (e: DateTimeParseException) {
    throw InvalidPayment(INVALID_CURSOR_MESSAGE)
}

/** Null means the default; outside 1..[MAX_PAGE_SIZE] throws [InvalidPayment]. */
fun Int?.toPageSize(): Int = when {
    this == null -> DEFAULT_PAGE_SIZE
    this in 1..MAX_PAGE_SIZE -> this
    else -> throw InvalidPayment("La cantidad por página tiene que estar entre 1 y $MAX_PAGE_SIZE.")
}

/** Body of POST /api/v1/payments/preview (CU-16 step 2). */
class PaymentPreviewRequest(
    val studentId: Long,
    val concept: PaymentConcept,
    @field:Schema(type = "string", pattern = MONTH_PATTERN, example = MONTH_EXAMPLE, description = "Only for a monthly fee")
    val period: YearMonth? = null,
    @field:Schema(description = "Only for a drop-in class")
    val bookingId: Long? = null,
    @field:Schema(description = "Whole pesos, greater than zero (D-50)")
    val amount: Int? = null,
    @field:Schema(type = "string", format = "date", description = "Not after today")
    val paidOn: LocalDate,
    val method: PaymentMethod,
)

/** Body of POST /api/v1/payments: the same data, plus the confirmation of a possible duplicate (CU-16 3a). */
class RecordPaymentRequest(
    val studentId: Long,
    val concept: PaymentConcept,
    @field:Schema(type = "string", pattern = MONTH_PATTERN, example = MONTH_EXAMPLE, description = "Only for a monthly fee")
    val period: YearMonth? = null,
    @field:Schema(description = "Only for a drop-in class")
    val bookingId: Long? = null,
    @field:Schema(description = "Whole pesos, greater than zero (D-50)")
    val amount: Int? = null,
    @field:Schema(type = "string", format = "date", description = "Not after today")
    val paidOn: LocalDate,
    val method: PaymentMethod,
    @field:Schema(description = "True to record a payment that the preview warned is a possible duplicate")
    val confirmDuplicate: Boolean = false,
)

fun PaymentPreviewRequest.toDomain() = PaymentRequest(studentId, concept, period, bookingId, amount, paidOn, method)

fun RecordPaymentRequest.toDomain() = PaymentRequest(studentId, concept, period, bookingId, amount, paidOn, method)

/** What is about to be recorded. [lessonDate] and [startTime] are set for a drop-in class. */
data class PaymentSummaryResponse(
    val studentId: Long,
    val studentName: String,
    val concept: PaymentConcept,
    @field:Schema(type = "string", pattern = MONTH_PATTERN, example = MONTH_EXAMPLE)
    val period: YearMonth?,
    val bookingId: Long?,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate?,
    @field:Schema(type = "string", example = "18:00", description = "HH:mm")
    val startTime: LocalTime?,
    val amount: Int,
    @field:Schema(type = "string", format = "date")
    val paidOn: LocalDate,
    val method: PaymentMethod,
)

/** A warning that does not block the payment (DI-22). Its `details` depend on the code. */
data class PaymentWarningResponse(
    @field:Schema(description = "possible_duplicate")
    val code: String,
    val message: String,
    val details: PossibleDuplicateDetails,
)

data class PaymentPreviewResponse(
    val summary: PaymentSummaryResponse,
    val warnings: List<PaymentWarningResponse>,
)

/** A recorded payment. */
data class PaymentResponse(
    val id: Long,
    val studentId: Long,
    val concept: PaymentConcept,
    @field:Schema(type = "string", pattern = MONTH_PATTERN, example = MONTH_EXAMPLE)
    val period: YearMonth?,
    val bookingId: Long?,
    val amount: Int,
    @field:Schema(type = "string", format = "date")
    val paidOn: LocalDate,
    val method: PaymentMethod,
    val recordedBy: Long,
    @field:Schema(type = "string", format = "date-time", description = INSTANT_DESCRIPTION)
    val recordedAt: Instant,
)

/** The payment and what it changed: the standing of a monthly student or the status of a drop-in class. */
data class RecordedPaymentResponse(
    val payment: PaymentResponse,
    @field:Schema(description = "After this payment. Null only when the student has no monthly span at all, current or closed (DI-111, DI-174)")
    val paymentStanding: PaymentStanding?,
    @field:ArraySchema(schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-10"))
    val owedMonths: List<YearMonth>,
    @field:Schema(description = "Only for a drop-in class payment (RN-11)")
    val prepaymentStatus: PrepaymentStatus?,
)

fun PaymentSummary.toResponse() = PaymentSummaryResponse(
    studentId, studentName, concept, period, bookingId, lessonDate, startTime, amount, paidOn, method,
)

fun PaymentWarning.toResponse() = PaymentWarningResponse(code, message, details)

fun PaymentPreview.toResponse() = PaymentPreviewResponse(summary.toResponse(), warnings.map { it.toResponse() })

fun Payment.toResponse() = PaymentResponse(id, studentId, concept, period, bookingId, amount, paidOn, method, recordedBy, recordedAt)

fun RecordedPayment.toResponse() = RecordedPaymentResponse(
    payment = payment.toResponse(),
    paymentStanding = monthlyStanding?.standing,
    owedMonths = monthlyStanding?.owedMonths.orEmpty(),
    prepaymentStatus = prepaymentStatus,
)

/** A person named in a payment: the student or whoever recorded it. */
data class PaymentPersonResponse(val id: Long, val name: String)

/** A payment as the lists show it. [lessonDate] is set for a drop-in class payment. */
data class PaymentItemResponse(
    val id: Long,
    val student: PaymentPersonResponse,
    val concept: PaymentConcept,
    @field:Schema(type = "string", pattern = MONTH_PATTERN, example = MONTH_EXAMPLE)
    val period: YearMonth?,
    val bookingId: Long?,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate?,
    val amount: Int,
    @field:Schema(type = "string", format = "date")
    val paidOn: LocalDate,
    val method: PaymentMethod,
    val recordedBy: PaymentPersonResponse,
    @field:Schema(type = "string", format = "date-time", description = INSTANT_DESCRIPTION)
    val recordedAt: Instant,
)

/** A page of payments, newest first (DI-115). */
data class PaymentPageResponse(
    val items: List<PaymentItemResponse>,
    @field:Schema(description = "Pass as cursor to get the next page; null on the last page")
    val nextCursor: String?,
)

fun PaymentListItem.toResponse() = PaymentItemResponse(
    id = id,
    student = PaymentPersonResponse(studentId, studentName),
    concept = concept,
    period = period,
    bookingId = bookingId,
    lessonDate = lessonDate,
    amount = amount,
    paidOn = paidOn,
    method = method,
    recordedBy = PaymentPersonResponse(recordedBy, recordedByName),
    recordedAt = recordedAt,
)

fun PaymentPage.toResponse() = PaymentPageResponse(items.map { it.toResponse() }, next?.toToken())
