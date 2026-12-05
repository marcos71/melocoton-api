package ar.melocoton.payments.application

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.payments.application.port.DropInBookingPayment
import ar.melocoton.payments.application.port.Payer
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.MonthlyFeeAccount
import ar.melocoton.payments.domain.MonthlySpan
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.payments.domain.monthlySpansOf
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.settings.domain.Settings
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.StudentNotFound
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset

/** The read use cases hand the payer's state to the domain and shape the answer; the rules are tested in the domain. */
class PaymentReadUseCasesTest {

    // Thursday 2026-11-19, 12:00 in Buenos Aires.
    private val clock = Clock.fixed(Instant.parse("2026-11-19T15:00:00Z"), ZoneOffset.UTC)
    private val queries = mockk<PaymentQueries>()
    private val settings = mockk<SettingsRepository> { every { get() } returns Settings(makeupHorizonDays = 60, paymentDueDay = 10, absenceMaxAgeMonths = 3, counterProposalTtlHours = 24) }

    /** An inactive payer has no open span: only the closed ones it was given (DI-111). */
    private fun monthly(
        id: Long,
        name: String,
        start: String,
        active: Boolean = true,
        paid: Set<String> = emptySet(),
        closed: List<MonthlySpan> = emptyList(),
    ) = Payer(
        id, name, active, EnrollmentType.MONTHLY,
        MonthlyFeeAccount(
            monthlySpansOf(closed, active, monthly = true, monthlyStartDate = LocalDate.parse(start)),
            paid.map { YearMonth.parse(it) }.toSet(),
        ),
    )

    private val dropIn = Payer(9, "Drop", true, EnrollmentType.DROP_IN, MonthlyFeeAccount(emptyList(), emptySet()))

    @Test
    fun `CU17_standingsKeepTheOrderOfTheQueryAndSkipPayersWithoutStanding`() {
        every { queries.findActivePayers(null) } returns listOf(
            monthly(1, "Ana", "2026-10-01", paid = setOf("2026-10", "2026-11")),
            monthly(2, "Beto", "2026-10-01", paid = setOf("2026-10")),
            monthly(3, "Carla", "2026-10-01", active = false),
            dropIn,
        )
        val standings = ListPaymentStandings(queries, settings, clock)

        val all = standings.list(null, null)
        val arrears = standings.list(PaymentStanding.IN_ARREARS, null)

        assertThat(all.map { it.name }).containsExactly("Ana", "Beto")
        assertThat(arrears.map { it.name }).containsExactly("Beto")
        assertThat(arrears.single().standing.owedMonths).containsExactly(YearMonth.of(2026, 11))
    }

    @Test
    fun `CU17_standingsOfOneStudentAskForThatStudentOnly`() {
        every { queries.findActivePayers(listOf(2L)) } returns listOf(monthly(2, "Beto", "2026-10-01"))

        assertThat(ListPaymentStandings(queries, settings, clock).list(null, 2).map { it.studentId }).containsExactly(2L)
    }

    @Test
    fun `DI122_anInactiveStudentWithoutClosedSpansHasNoStanding`() {
        every { queries.findPayer(3) } returns monthly(3, "Carla", "2026-09-01", active = false)
        every { queries.findByStudent(3) } returns emptyList()
        every { queries.findDropInBookings(3) } returns listOf(scheduledBooking())

        val result = GetStudentPayments(queries, settings, clock).get(3)

        assertThat(result.monthlyStanding).isNull()
        assertThat(result.dropInBookings).isEmpty()
    }

    @Test
    fun `DI122_anInactiveStudentWithAClosedSpanShowsItsStandingButIsOfferedNothing`() {
        val closed = listOf(MonthlySpan(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30)))
        every { queries.findPayer(3) } returns monthly(3, "Carla", "2026-09-01", active = false, closed = closed)
        every { queries.findByStudent(3) } returns emptyList()
        every { queries.findDropInBookings(3) } returns emptyList()

        assertThat(GetStudentPayments(queries, settings, clock).get(3).monthlyStanding?.owedMonths).containsExactly(YearMonth.of(2026, 9))
        assertThat(GetPayableItems(queries, settings, clock).get(3).periods).isEmpty()
    }

    @Test
    fun `DI174_aDropInStudentIsListedOnlyWhileItOwesAPastSpan`() {
        val withDebt = Payer(
            8, "Eva", true, EnrollmentType.DROP_IN,
            MonthlyFeeAccount(listOf(MonthlySpan(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 30))), emptySet()),
        )
        val paidUp = Payer(
            7, "Dana", true, EnrollmentType.DROP_IN,
            MonthlyFeeAccount(
                listOf(MonthlySpan(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 30))),
                setOf(YearMonth.of(2026, 8), YearMonth.of(2026, 9)),
            ),
        )
        every { queries.findActivePayers(null) } returns listOf(paidUp, withDebt, dropIn)

        val listed = ListPaymentStandings(queries, settings, clock).list(null, null)

        assertThat(listed.map { it.name }).containsExactly("Eva")
        assertThat(listed.single().standing.owedMonths).containsExactly(YearMonth.of(2026, 8), YearMonth.of(2026, 9))
    }

    @Test
    fun `DI112_anInactiveStudentIsOfferedNothing`() {
        every { queries.findPayer(3) } returns monthly(3, "Carla", "2026-09-01", active = false)
        every { queries.findDropInBookings(3) } returns listOf(scheduledBooking())

        val result = GetPayableItems(queries, settings, clock).get(3)

        assertThat(result.periods).isEmpty()
        assertThat(result.dropInBookings).isEmpty()
    }

    private fun scheduledBooking() =
        DropInBookingPayment(1, LocalDate.of(2026, 12, 1), LocalTime.of(18, 0), BookingStatus.SCHEDULED, prepaid = false)

    @Test
    fun `DI118_aDropInStudentsCancelledBookingsAreLeftOut`() {
        every { queries.findPayer(9) } returns dropIn
        every { queries.findByStudent(9) } returns emptyList()
        val scheduled = DropInBookingPayment(1, LocalDate.of(2026, 12, 1), LocalTime.of(18, 0), BookingStatus.SCHEDULED, prepaid = false)
        val cancelled = scheduled.copy(id = 2, status = BookingStatus.CANCELLED)
        every { queries.findDropInBookings(9) } returns listOf(scheduled, cancelled)

        assertThat(GetStudentPayments(queries, settings, clock).get(9).dropInBookings).containsExactly(scheduled)
        assertThat(GetPayableItems(queries, settings, clock).get(9).dropInBookings).containsExactly(scheduled)
    }

    @Test
    fun `DI127_payableItemsCarryTheEnrollmentTypeOfTheStudent`() {
        every { queries.findPayer(1) } returns monthly(1, "Ana", "2026-10-01")
        every { queries.findPayer(9) } returns dropIn
        every { queries.findDropInBookings(any()) } returns emptyList()

        assertThat(GetPayableItems(queries, settings, clock).get(1).enrollmentType).isEqualTo(EnrollmentType.MONTHLY)
        assertThat(GetPayableItems(queries, settings, clock).get(9).enrollmentType).isEqualTo(EnrollmentType.DROP_IN)
    }

    @Test
    fun `CU16_anUnknownStudentIsNotFound`() {
        every { queries.findPayer(404) } returns null

        assertThatThrownBy { GetStudentPayments(queries, settings, clock).get(404) }.isInstanceOf(StudentNotFound::class.java)
        assertThatThrownBy { GetPayableItems(queries, settings, clock).get(404) }.isInstanceOf(StudentNotFound::class.java)
    }
}
