package ar.melocoton.payments.domain

import java.time.LocalDate
import java.time.YearMonth

/** What the lead teacher asks to record (CU-16 step 2), before any rule has looked at it. */
data class PaymentRequest(
    val studentId: Long,
    val concept: PaymentConcept,
    val period: YearMonth?,
    val bookingId: Long?,
    val amount: Int?,
    val paidOn: LocalDate,
    val method: PaymentMethod,
)

/** The drop-in booking a payment points at, as far as the payment rules need to know. */
data class PayableBooking(val id: Long, val cancelled: Boolean)

/** A warning the preview shows without blocking (CU-16 3a, DI-22). */
data class PaymentWarning(val code: String, val message: String, val details: PossibleDuplicateDetails)

/** A payment that passed every rule and is ready to be stored (RN-06, D-49, D-50). Only [create] builds one. */
class NewPayment private constructor(
    val studentId: Long,
    val concept: PaymentConcept,
    val period: YearMonth?,
    val bookingId: Long?,
    val amount: Int,
    val paidOn: LocalDate,
    val method: PaymentMethod,
) {

    /** Fails with [PossibleDuplicate] unless the teacher already confirmed the duplicate (CU-16 3a). */
    fun requireConfirmedIfDuplicate(existing: Payment?, confirmDuplicate: Boolean) {
        if (existing != null && !confirmDuplicate) throw PossibleDuplicate(existing)
    }

    fun warningsFor(existing: Payment?): List<PaymentWarning> =
        listOfNotNull(
            existing?.let {
                PaymentWarning(POSSIBLE_DUPLICATE_CODE, possibleDuplicateMessage(it.concept), PossibleDuplicateDetails.of(it))
            },
        )

    companion object {
        fun create(
            request: PaymentRequest,
            payerActive: Boolean,
            account: MonthlyFeeAccount,
            booking: PayableBooking?,
            paymentDueDay: Int,
            today: LocalDate,
        ): NewPayment {
            if (!payerActive) throw InactivePayer()
            val amount = request.amount?.takeIf { it > 0 }
                ?: throw InvalidPayment("El monto es obligatorio y tiene que ser mayor a cero.")
            if (request.paidOn > today) throw InvalidPayment("La fecha de pago no puede ser posterior a hoy.")
            when (request.concept) {
                PaymentConcept.MONTHLY_FEE -> requireMonthlyFee(request, account, paymentDueDay, today)
                PaymentConcept.DROP_IN_CLASS -> requireDropInClass(request, booking)
            }
            return NewPayment(
                studentId = request.studentId,
                concept = request.concept,
                period = request.period,
                bookingId = request.bookingId,
                amount = amount,
                paidOn = request.paidOn,
                method = request.method,
            )
        }

        private fun requireMonthlyFee(
            request: PaymentRequest,
            account: MonthlyFeeAccount,
            paymentDueDay: Int,
            today: LocalDate,
        ) {
            if (request.bookingId != null) throw InvalidPayment("Una mensualidad no se asocia a una reserva.")
            val period = request.period ?: throw InvalidPayment("El mes es obligatorio para una mensualidad.")
            account.requirePayable(period, paymentDueDay, today)
        }

        private fun requireDropInClass(request: PaymentRequest, booking: PayableBooking?) {
            if (request.period != null) throw InvalidPayment("Una clase suelta no se asocia a un mes.")
            if (request.bookingId == null) throw InvalidPayment("La reserva es obligatoria para una clase suelta.")
            if (booking == null || booking.cancelled) throw BookingNotPayable()
        }
    }
}
