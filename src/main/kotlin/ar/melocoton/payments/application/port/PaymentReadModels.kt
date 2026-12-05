package ar.melocoton.payments.application.port

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.bookings.domain.prepaymentStatusOf
import ar.melocoton.payments.domain.MonthlyFeeAccount
import ar.melocoton.payments.domain.MonthlyStanding
import ar.melocoton.payments.domain.PayablePeriod
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import ar.melocoton.payments.domain.listedDropInBookingsOf
import ar.melocoton.payments.domain.payableDropInBookingsOf
import ar.melocoton.payments.domain.payablePeriodsOf
import ar.melocoton.payments.domain.standingOf
import ar.melocoton.students.domain.EnrollmentType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * Who pays: a student with what the payment rules need to know. The account has the spans of the student
 * (closed ones from the audit, an open one while active and monthly), so a drop-in student who was never
 * monthly has none; [active] still decides who can be charged (DI-112).
 * The rules are the domain's [standingOf], [payablePeriodsOf], [payableDropInBookingsOf] and [listedDropInBookingsOf];
 * these methods only pass the payer's state to them.
 */
data class Payer(
    val studentId: Long,
    val name: String,
    val active: Boolean,
    val enrollmentType: EnrollmentType,
    val account: MonthlyFeeAccount,
) {
    private val monthly get() = enrollmentType == EnrollmentType.MONTHLY

    fun standing(paymentDueDay: Int, today: LocalDate): MonthlyStanding? =
        account.standingOf(paymentDueDay, today)

    /** The standing the "who owes" list shows: a monthly student always has one, a drop-in only while it owes a past span (DI-174). */
    fun listedStanding(paymentDueDay: Int, today: LocalDate): MonthlyStanding? =
        standing(paymentDueDay, today)?.takeIf { monthly || it.owedMonths.isNotEmpty() }

    fun payablePeriods(paymentDueDay: Int, today: LocalDate): List<PayablePeriod> =
        account.payablePeriodsOf(active, paymentDueDay, today)

    fun payableDropInBookings(bookings: List<DropInBookingPayment>): List<DropInBookingPayment> =
        payableDropInBookingsOf(active, bookings) { it.cancelled }

    fun listedDropInBookings(bookings: List<DropInBookingPayment>): List<DropInBookingPayment> =
        listedDropInBookingsOf(monthly, bookings) { it.cancelled }

    /** The standing once [period] is paid, as the confirmation of a payment shows it. */
    fun standingAfterPaying(period: YearMonth, paymentDueDay: Int, today: LocalDate): MonthlyStanding? =
        copy(account = account.withPaid(period)).standing(paymentDueDay, today)
}

/** A drop-in booking of a student and whether it is paid (RN-11). */
data class DropInBookingPayment(
    val id: Long,
    val lessonDate: LocalDate,
    val startTime: LocalTime,
    val status: BookingStatus,
    val prepaid: Boolean,
) {
    val cancelled get() = status == BookingStatus.CANCELLED
    val prepaymentStatus: PrepaymentStatus get() = requireNotNull(prepaymentStatusOf(BookingType.DROP_IN, prepaid))
}

/** What the payment list narrows by; a null field does not filter (CU-17). */
data class PaymentFilter(
    val studentId: Long? = null,
    val concept: PaymentConcept? = null,
    val period: YearMonth? = null,
)

/** A payment with the names a screen shows. [lessonDate] is set for a drop-in class payment. */
data class PaymentListItem(
    val id: Long,
    val studentId: Long,
    val studentName: String,
    val concept: PaymentConcept,
    val period: YearMonth?,
    val bookingId: Long?,
    val lessonDate: LocalDate?,
    val amount: Int,
    val paidOn: LocalDate,
    val method: PaymentMethod,
    val recordedBy: Long,
    val recordedByName: String,
    val recordedAt: Instant,
)

/** Position in the list: payments are ordered by paid-on and id, newest first (DI-115). */
data class PaymentCursor(val paidOn: LocalDate, val id: Long)

data class PaymentPage(val items: List<PaymentListItem>, val next: PaymentCursor?)
