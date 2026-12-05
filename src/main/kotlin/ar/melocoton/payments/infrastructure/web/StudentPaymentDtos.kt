package ar.melocoton.payments.infrastructure.web

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.payments.application.PayableItems
import ar.melocoton.payments.application.StudentPayments
import ar.melocoton.payments.application.port.DropInBookingPayment
import ar.melocoton.payments.domain.PayablePeriod
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.students.domain.EnrollmentType
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** A drop-in class and whether it is paid (RN-11). */
data class DropInBookingPaymentResponse(
    val id: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(type = "string", example = "18:00", description = "HH:mm")
    val startTime: LocalTime,
    val status: BookingStatus,
    val prepaymentStatus: PrepaymentStatus,
)

/**
 * A student's payments and standing. An empty `payments` means no payment recorded yet. The standing is
 * null only when the student has no monthly span at all (DI-111, DI-174); `dropInBookings` has the drop-in classes that
 * are not cancelled and is empty for a monthly student.
 */
data class StudentPaymentsResponse(
    val enrollmentType: EnrollmentType,
    val paymentStanding: PaymentStanding?,
    @field:ArraySchema(schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-10"))
    val owedMonths: List<YearMonth>,
    @field:Schema(description = "Newest first")
    val payments: List<PaymentItemResponse>,
    val dropInBookings: List<DropInBookingPaymentResponse>,
)

/** A month that can be paid now; `owed` is true when its due date has passed. */
data class PayablePeriodResponse(
    @field:Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-11")
    val period: YearMonth,
    val owed: Boolean,
)

/** What the payment form offers: months oldest first (the first owed one is the default) and drop-in classes by date (DI-127). */
data class PayableItemsResponse(
    val enrollmentType: EnrollmentType,
    val periods: List<PayablePeriodResponse>,
    val dropInBookings: List<DropInBookingPaymentResponse>,
)

fun DropInBookingPayment.toResponse() = DropInBookingPaymentResponse(id, lessonDate, startTime, status, prepaymentStatus)

fun PayablePeriod.toResponse() = PayablePeriodResponse(period, owed)

fun StudentPayments.toResponse() = StudentPaymentsResponse(
    enrollmentType = enrollmentType,
    paymentStanding = monthlyStanding?.standing,
    owedMonths = monthlyStanding?.owedMonths.orEmpty(),
    payments = payments.map { it.toResponse() },
    dropInBookings = dropInBookings.map { it.toResponse() },
)

fun PayableItems.toResponse() = PayableItemsResponse(
    enrollmentType = enrollmentType,
    periods = periods.map { it.toResponse() },
    dropInBookings = dropInBookings.map { it.toResponse() },
)
