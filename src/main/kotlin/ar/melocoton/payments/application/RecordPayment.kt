package ar.melocoton.payments.application

import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.bookings.domain.prepaymentStatusOf
import ar.melocoton.payments.application.port.DropInBookingPayment
import ar.melocoton.payments.application.port.Payer
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.application.port.PaymentRepository
import ar.melocoton.payments.domain.MonthlyStanding
import ar.melocoton.payments.domain.NewPayment
import ar.melocoton.payments.domain.PayableBooking
import ar.melocoton.payments.domain.Payment
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import ar.melocoton.payments.domain.PaymentRequest
import ar.melocoton.payments.domain.PaymentWarning
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** What the confirmation screen shows before the payment is saved (CU-16 step 3). */
data class PaymentSummary(
    val studentId: Long,
    val studentName: String,
    val concept: PaymentConcept,
    val period: YearMonth?,
    val bookingId: Long?,
    val lessonDate: LocalDate?,
    val startTime: LocalTime?,
    val amount: Int,
    val paidOn: LocalDate,
    val method: PaymentMethod,
)

data class PaymentPreview(val summary: PaymentSummary, val warnings: List<PaymentWarning>)

/**
 * A payment that was just recorded with its effect: the monthly standing after it (null for a drop-in or an
 * inactive student, DI-121) or the prepayment status of the class (RN-11).
 */
data class RecordedPayment(
    val payment: Payment,
    val monthlyStanding: MonthlyStanding?,
    val prepaymentStatus: PrepaymentStatus?,
)

/**
 * CU-16: the lead teacher records a payment, after seeing its summary and any warning (RN-06, D-49, DI-22).
 *
 * Lock order: the student row. Payments of one student are serialized by it, so the duplicate check, which
 * runs after taking the lock, sees every payment committed before (CU-16 3a). The preview takes no lock:
 * it is advice, and [record] checks again.
 */
@Service
class RecordPayment(
    private val students: StudentRepository,
    private val payments: PaymentRepository,
    private val queries: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun preview(request: PaymentRequest): PaymentPreview {
        val payer = queries.findPayer(request.studentId) ?: throw StudentNotFound()
        val prepared = prepare(request, payer)
        val existing = findDuplicate(request)
        return PaymentPreview(prepared.summary, prepared.payment.warningsFor(existing))
    }

    @Transactional
    fun record(request: PaymentRequest, confirmDuplicate: Boolean, recordedBy: Long): RecordedPayment {
        students.lockById(request.studentId) ?: throw StudentNotFound()
        val payer = queries.findPayer(request.studentId) ?: throw StudentNotFound()
        val prepared = prepare(request, payer)
        prepared.payment.requireConfirmedIfDuplicate(findDuplicate(request), confirmDuplicate)

        val saved = payments.create(prepared.payment, recordedBy, clock.instant())
        val standing = saved.period?.let { payer.standingAfterPaying(it, prepared.paymentDueDay, prepared.today) }
        return RecordedPayment(saved, standing, prepaidStatusOf(saved))
    }

    private class Prepared(val payment: NewPayment, val summary: PaymentSummary, val paymentDueDay: Int, val today: LocalDate)

    private fun prepare(request: PaymentRequest, payer: Payer): Prepared {
        val paymentDueDay = settings.get().paymentDueDay
        val today = today()
        val booking = request.bookingId?.let { queries.findDropInBooking(it, request.studentId) }
        val payment = NewPayment.create(
            request = request,
            payerActive = payer.active,
            account = payer.account,
            booking = booking?.let { PayableBooking(it.id, it.cancelled) },
            paymentDueDay = paymentDueDay,
            today = today,
        )
        return Prepared(payment, summaryOf(payment, payer, booking), paymentDueDay, today)
    }

    private fun findDuplicate(request: PaymentRequest): Payment? =
        payments.findLatestDuplicate(request.studentId, request.concept, request.period, request.bookingId)

    private fun summaryOf(payment: NewPayment, payer: Payer, booking: DropInBookingPayment?) = PaymentSummary(
        studentId = payment.studentId,
        studentName = payer.name,
        concept = payment.concept,
        period = payment.period,
        bookingId = payment.bookingId,
        lessonDate = booking?.lessonDate,
        startTime = booking?.startTime,
        amount = payment.amount,
        paidOn = payment.paidOn,
        method = payment.method,
    )

    /** Only a drop-in class payment points at a booking, and that booking is now paid (RN-11). */
    private fun prepaidStatusOf(saved: Payment): PrepaymentStatus? =
        saved.bookingId?.let { prepaymentStatusOf(BookingType.DROP_IN, prepaid = true) }

    private fun today(): LocalDate = WorkshopTime.now(clock).toLocalDate()
}
