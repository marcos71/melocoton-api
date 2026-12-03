package ar.melocoton.payments.application

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.payments.application.port.DropInBookingPayment
import ar.melocoton.payments.application.port.Payer
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.application.port.PaymentRepository
import ar.melocoton.payments.domain.MonthlyFeeAccount
import ar.melocoton.payments.domain.MonthlySpan
import ar.melocoton.payments.domain.NewPayment
import ar.melocoton.payments.domain.Payment
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import ar.melocoton.payments.domain.PaymentRequest
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.payments.domain.PossibleDuplicate
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.settings.domain.Settings
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.Student
import ar.melocoton.students.domain.StudentNotFound
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset

/** The use case coordinates ports and the domain: what it loads, in which order, and what it saves. */
class RecordPaymentTest {

    // Thursday 2026-11-19, 12:00 in Buenos Aires.
    private val now = Instant.parse("2026-11-19T15:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val today = LocalDate.of(2026, 11, 19)
    private val november = YearMonth.of(2026, 11)

    private val students = mockk<StudentRepository>()
    private val payments = mockk<PaymentRepository>()
    private val queries = mockk<PaymentQueries>()
    private val settings = mockk<SettingsRepository> { every { get() } returns Settings(makeupHorizonDays = 60, paymentDueDay = 10, absenceMaxAgeMonths = 3, counterProposalTtlHours = 24) }

    private val recordPayment = RecordPayment(students, payments, queries, settings, clock)

    private fun monthlyPayer(start: LocalDate = LocalDate.of(2026, 10, 1), paid: Set<YearMonth> = emptySet()) = Payer(
        studentId = 5, name = "Lucía", active = true, enrollmentType = EnrollmentType.MONTHLY,
        account = MonthlyFeeAccount(listOf(MonthlySpan(start, null)), paid),
    )

    private val dropInPayer = Payer(
        studentId = 5, name = "Lucía", active = true, enrollmentType = EnrollmentType.DROP_IN,
        account = MonthlyFeeAccount(emptyList(), emptySet()),
    )

    private fun monthlyRequest(period: YearMonth = november) =
        PaymentRequest(5, PaymentConcept.MONTHLY_FEE, period, null, 45000, today, PaymentMethod.CASH)

    private val dropInRequest = PaymentRequest(5, PaymentConcept.DROP_IN_CLASS, null, 70, 12000, today, PaymentMethod.TRANSFER)

    private fun saved(request: PaymentRequest, id: Long = 1) = Payment(
        id, request.studentId, request.concept, request.period, request.bookingId, request.amount!!, request.paidOn,
        request.method, recordedBy = 9, recordedAt = now,
    )

    private fun givenStudent(payer: Payer) {
        every { students.lockById(5) } returns Student(5, payer.enrollmentType, null, payer.account.spans.firstOrNull()?.start)
        every { queries.findPayer(5) } returns payer
        every { payments.findLatestDuplicate(any(), any(), any(), any()) } returns null
        every { payments.create(any(), any(), any()) } answers { saved(monthlyRequest()) }
    }

    @Test
    fun `CU16_recordLocksTheStudentBeforeCheckingForDuplicates`() {
        givenStudent(monthlyPayer())

        recordPayment.record(monthlyRequest(), confirmDuplicate = false, recordedBy = 9)

        verifyOrder {
            students.lockById(5)
            queries.findPayer(5)
            payments.findLatestDuplicate(5, PaymentConcept.MONTHLY_FEE, november, null)
            payments.create(any(), 9, now)
        }
    }

    @Test
    fun `CU16_4a_previewSavesNothing`() {
        givenStudent(monthlyPayer())
        every { payments.findLatestDuplicate(5, PaymentConcept.MONTHLY_FEE, november, null) } returns saved(monthlyRequest(), id = 3)

        val preview = recordPayment.preview(monthlyRequest())

        assertThat(preview.warnings.single().code).isEqualTo("possible_duplicate")
        assertThat(preview.summary.studentName).isEqualTo("Lucía")
        verify(exactly = 0) { payments.create(any(), any(), any()) }
        verify(exactly = 0) { students.lockById(any()) }
    }

    @Test
    fun `CU16_aDuplicateWithoutConfirmationIsNotSaved`() {
        givenStudent(monthlyPayer())
        every { payments.findLatestDuplicate(5, PaymentConcept.MONTHLY_FEE, november, null) } returns saved(monthlyRequest(), id = 3)

        assertThatThrownBy { recordPayment.record(monthlyRequest(), confirmDuplicate = false, recordedBy = 9) }
            .isInstanceOf(PossibleDuplicate::class.java)
        verify(exactly = 0) { payments.create(any(), any(), any()) }

        recordPayment.record(monthlyRequest(), confirmDuplicate = true, recordedBy = 9)
        verify(exactly = 1) { payments.create(any(), any(), any()) }
    }

    @Test
    fun `CU16_theStandingAfterAMonthlyFeeCountsTheNewPayment`() {
        // Started in October and paid it: only November is owed, and paying it leaves the student up to date.
        givenStudent(monthlyPayer(paid = setOf(YearMonth.of(2026, 10))))
        val newPayment = slot<NewPayment>()
        every { payments.create(capture(newPayment), 9, now) } answers { saved(monthlyRequest()) }

        val recorded = recordPayment.record(monthlyRequest(), confirmDuplicate = false, recordedBy = 9)

        assertThat(newPayment.captured.period).isEqualTo(november)
        assertThat(recorded.monthlyStanding?.standing).isEqualTo(PaymentStanding.UP_TO_DATE)
        assertThat(recorded.monthlyStanding?.owedMonths).isEmpty()
        assertThat(recorded.prepaymentStatus).isNull()
    }

    @Test
    fun `RN11_aDropInPaymentReturnsPrepaid`() {
        givenStudent(dropInPayer)
        every { queries.findDropInBooking(70, 5) } returns
            DropInBookingPayment(70, LocalDate.of(2026, 12, 1), LocalTime.of(18, 0), BookingStatus.SCHEDULED, prepaid = false)
        every { payments.create(any(), any(), any()) } answers { saved(dropInRequest) }

        val recorded = recordPayment.record(dropInRequest, confirmDuplicate = false, recordedBy = 9)

        assertThat(recorded.prepaymentStatus).isEqualTo(PrepaymentStatus.PREPAID)
        assertThat(recorded.monthlyStanding).isNull()
    }

    @Test
    fun `CU16_anUnknownStudentIsNotFound`() {
        every { students.lockById(5) } returns null
        every { queries.findPayer(5) } returns null

        assertThatThrownBy { recordPayment.record(monthlyRequest(), confirmDuplicate = false, recordedBy = 9) }
            .isInstanceOf(StudentNotFound::class.java)
        assertThatThrownBy { recordPayment.preview(monthlyRequest()) }.isInstanceOf(StudentNotFound::class.java)
        verify(exactly = 0) { payments.create(any(), any(), any()) }
    }
}
