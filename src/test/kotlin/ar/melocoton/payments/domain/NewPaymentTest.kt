package ar.melocoton.payments.domain

import ar.melocoton.shared.domain.Role
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.catchThrowable
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

class NewPaymentTest {

    private val today = LocalDate.parse("2026-11-19")
    private val dueDay = 10
    private val account = MonthlyFeeAccount(listOf(MonthlySpan(LocalDate.parse("2026-09-01"), null)), emptySet())

    private fun monthlyRequest(
        amount: Int? = 5000,
        period: YearMonth? = YearMonth.of(2026, 11),
        bookingId: Long? = null,
        paidOn: LocalDate = today,
    ) = PaymentRequest(1, PaymentConcept.MONTHLY_FEE, period, bookingId, amount, paidOn, PaymentMethod.CASH)

    private fun dropInRequest(period: YearMonth? = null, bookingId: Long? = 7) =
        PaymentRequest(1, PaymentConcept.DROP_IN_CLASS, period, bookingId, 2000, today, PaymentMethod.TRANSFER)

    private fun create(
        request: PaymentRequest,
        active: Boolean = true,
        booking: PayableBooking? = null,
    ) = NewPayment.create(request, active, account, booking, dueDay, today)

    private fun existingPayment(concept: PaymentConcept = PaymentConcept.MONTHLY_FEE) = Payment(
        id = 42,
        studentId = 1,
        concept = concept,
        period = YearMonth.of(2026, 11),
        bookingId = null,
        amount = 5000,
        paidOn = LocalDate.parse("2026-11-12"),
        method = PaymentMethod.TRANSFER,
        recordedBy = 9,
        recordedAt = Instant.parse("2026-11-12T15:00:00Z"),
    )

    private fun rejectedWith(request: PaymentRequest, message: String) =
        assertThatThrownBy { create(request) }
            .isInstanceOfSatisfying(InvalidPayment::class.java) { assertThat(it.message).isEqualTo(message) }

    @Test
    fun `CU16_3b_theAmountIsRequiredAndPositive`() {
        val message = "El monto es obligatorio y tiene que ser mayor a cero."

        rejectedWith(monthlyRequest(amount = null), message)
        rejectedWith(monthlyRequest(amount = 0), message)
        rejectedWith(monthlyRequest(amount = -5), message)
    }

    @Test
    fun `DI117_paidOnCannotBeInTheFuture`() {
        rejectedWith(monthlyRequest(paidOn = today.plusDays(1)), "La fecha de pago no puede ser posterior a hoy.")
        assertThat(create(monthlyRequest(paidOn = today)).paidOn).isEqualTo(today)
    }

    @Test
    fun `CU16_aMonthlyFeeNeedsAPeriodAndNoBooking`() {
        rejectedWith(monthlyRequest(period = null), "El mes es obligatorio para una mensualidad.")
        rejectedWith(monthlyRequest(bookingId = 7), "Una mensualidad no se asocia a una reserva.")
    }

    @Test
    fun `CU16_aDropInPaymentNeedsABookingAndNoPeriod`() {
        val booking = PayableBooking(7, cancelled = false)

        rejectedWith(dropInRequest(bookingId = null), "La reserva es obligatoria para una clase suelta.")
        assertThatThrownBy { create(dropInRequest(period = YearMonth.of(2026, 11)), booking = booking) }
            .isInstanceOf(InvalidPayment::class.java)
        assertThat(create(dropInRequest(), booking = booking).bookingId).isEqualTo(7)
    }

    @Test
    fun `DI118_aBookingOfAnotherStudentOrCancelledIsNotPayable`() {
        assertThatThrownBy { create(dropInRequest(), booking = null) }.isInstanceOf(BookingNotPayable::class.java)
        assertThatThrownBy { create(dropInRequest(), booking = PayableBooking(7, cancelled = true)) }
            .isInstanceOf(BookingNotPayable::class.java)
    }

    @Test
    fun `DI112_anInactiveStudentCannotPay`() {
        assertThatThrownBy { create(monthlyRequest(), active = false) }
            .isInstanceOfSatisfying(InactivePayer::class.java) { assertThat(it.code).isEqualTo("student_inactive") }
    }

    @Test
    fun `CP18_aFutureMonthIsRejectedBeforeAnythingElse`() {
        assertThatThrownBy { create(monthlyRequest(period = YearMonth.of(2026, 12))) }
            .isInstanceOf(FuturePeriod::class.java)
    }

    @Test
    fun `CU16_3a_aDuplicateNeedsConfirmation`() {
        val payment = create(monthlyRequest())

        assertThatThrownBy { payment.requireConfirmedIfDuplicate(existingPayment(), confirmDuplicate = false) }
            .isInstanceOf(PossibleDuplicate::class.java)
        payment.requireConfirmedIfDuplicate(existingPayment(), confirmDuplicate = true)
        payment.requireConfirmedIfDuplicate(null, confirmDuplicate = false)
    }

    @Test
    fun `DI114_theWarningAndTheErrorCarryTheSameDetails`() {
        val payment = create(monthlyRequest())
        val existing = existingPayment()

        val warning = payment.warningsFor(existing).single()
        val error = catchThrowable { payment.requireConfirmedIfDuplicate(existing, confirmDuplicate = false) }

        assertThat(error).isInstanceOf(PossibleDuplicate::class.java)
        val violation = error as PossibleDuplicate
        assertThat(warning.code).isEqualTo(violation.code)
        assertThat(warning.message).isEqualTo(violation.message)
        assertThat(warning.details).isEqualTo(violation.details)
        assertThat(warning.details.existingPayment)
            .isEqualTo(ExistingPayment(42, LocalDate.parse("2026-11-12"), 5000, PaymentMethod.TRANSFER))
        assertThat(payment.warningsFor(null)).isEmpty()
    }

    @Test
    fun `DI114_theDuplicateMessageNamesTheMonthOrTheClass`() {
        assertThat(PossibleDuplicate(existingPayment()).message).contains("de ese mes")
        assertThat(PossibleDuplicate(existingPayment(PaymentConcept.DROP_IN_CLASS)).message).contains("de esa clase")
    }

    @Test
    fun `D29_onlyTheLeadTeacherSeesPayments`() {
        assertThat(canSeePayments(Role.LEAD_TEACHER)).isTrue()
        assertThat(canSeePayments(Role.ASSISTANT_TEACHER)).isFalse()
        assertThat(canSeePayments(Role.STUDENT)).isFalse()
    }
}
