package ar.melocoton.payments.infrastructure.persistence

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.payments.application.port.PaymentCursor
import ar.melocoton.payments.application.port.PaymentFilter
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.application.port.PaymentRepository
import ar.melocoton.payments.domain.MonthlyFeeAccount
import ar.melocoton.payments.domain.MonthlySpan
import ar.melocoton.payments.domain.NewPayment
import ar.melocoton.payments.domain.PayableBooking
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import ar.melocoton.payments.domain.PaymentRequest
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.students.domain.EnrollmentType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** The payment write and read sides against the test database; each test is rolled back. */
@SpringBootTest
@Transactional
class PaymentPersistenceTest(
    @Autowired private val payments: PaymentRepository,
    @Autowired private val queries: PaymentQueries,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2026, 11, 19)
    private val recordedAt = Instant.parse("2026-11-19T15:00:00Z")
    private val november = YearMonth.of(2026, 11)

    private fun teacher() = fixtures.user("LEAD_TEACHER")

    /** Builds a payment through the domain factory, the only way to make one. */
    private fun newPayment(
        studentId: Long,
        concept: PaymentConcept = PaymentConcept.MONTHLY_FEE,
        period: YearMonth? = november,
        bookingId: Long? = null,
        paidOn: LocalDate = today,
    ): NewPayment {
        val request = PaymentRequest(studentId, concept, period, bookingId, 45000, paidOn, PaymentMethod.CASH)
        val account = MonthlyFeeAccount(listOf(MonthlySpan(LocalDate.of(2026, 1, 1), null)), emptySet())
        return NewPayment.create(request, true, account, bookingId?.let { PayableBooking(it, false) }, 10, today)
    }

    private fun record(studentId: Long, recordedBy: Long, period: YearMonth = november, paidOn: LocalDate = today) =
        payments.create(newPayment(studentId, period = period, paidOn = paidOn), recordedBy, recordedAt)

    private fun recordDropIn(studentId: Long, bookingId: Long, recordedBy: Long) =
        payments.create(newPayment(studentId, PaymentConcept.DROP_IN_CLASS, null, bookingId), recordedBy, recordedAt)

    @Test
    fun `RN06_aRecordedPaymentIsStoredWithItsMonthAsTheFirstDay`() {
        val student = fixtures.monthlyStudent()

        val payment = record(student, teacher())

        assertThat(jdbc.queryForObject("SELECT period FROM payment WHERE id = ?", LocalDate::class.java, payment.id))
            .isEqualTo(LocalDate.of(2026, 11, 1))
        assertThat(payment.period).isEqualTo(november)
        assertThat(payment.studentId).isEqualTo(student)
        assertThat(payment.recordedAt).isEqualTo(recordedAt)
    }

    @Test
    fun `CU16_3a_findsTheDuplicateByPeriodAndByBooking`() {
        val teacher = teacher()
        val student = fixtures.monthlyStudent()
        val other = fixtures.monthlyStudent()
        val bookingStudent = fixtures.dropInStudent()
        val booking = fixtures.booking(bookingStudent, fixtures.slot(), type = "DROP_IN")
        record(student, teacher)
        val latest = record(student, teacher)
        val dropInPayment = recordDropIn(bookingStudent, booking, teacher)

        assertThat(payments.findLatestDuplicate(student, PaymentConcept.MONTHLY_FEE, november, null)?.id).isEqualTo(latest.id)
        assertThat(payments.findLatestDuplicate(student, PaymentConcept.MONTHLY_FEE, YearMonth.of(2026, 10), null)).isNull()
        assertThat(payments.findLatestDuplicate(other, PaymentConcept.MONTHLY_FEE, november, null)).isNull()
        assertThat(payments.findLatestDuplicate(bookingStudent, PaymentConcept.DROP_IN_CLASS, null, booking)?.id)
            .isEqualTo(dropInPayment.id)
        assertThat(payments.findLatestDuplicate(other, PaymentConcept.DROP_IN_CLASS, null, booking)).isNull()
        assertThat(payments.findLatestDuplicate(bookingStudent, PaymentConcept.MONTHLY_FEE, november, null)).isNull()
    }

    @Test
    fun `RN12_aPayerHasOneSpanFromTheMonthlyStartDateAndItsPaidMonths`() {
        val student = fixtures.monthlyStudent(startDate = LocalDate.of(2026, 9, 15))
        record(student, teacher())
        record(student, teacher(), period = YearMonth.of(2026, 10))
        record(student, teacher())

        val payer = queries.findPayer(student)!!

        assertThat(payer.enrollmentType).isEqualTo(EnrollmentType.MONTHLY)
        assertThat(payer.active).isTrue()
        assertThat(payer.account.spans).containsExactly(MonthlySpan(LocalDate.of(2026, 9, 15), null))
        assertThat(payer.account.paidPeriods).containsExactlyInAnyOrder(november, YearMonth.of(2026, 10))
        assertThat(queries.findPayer(fixtures.user("LEAD_TEACHER"))).isNull()
    }

    @Test
    fun `DI121_aDropInPayerHasNoSpans`() {
        val payer = queries.findPayer(fixtures.dropInStudent())!!

        assertThat(payer.enrollmentType).isEqualTo(EnrollmentType.DROP_IN)
        assertThat(payer.account.spans).isEmpty()
        assertThat(payer.standing(10, today)).isNull()
    }

    @Test
    fun `RN12_monthlyPayersExcludeDropInAndInactiveStudentsByDefault`() {
        val teacher = teacher()
        val active = fixtures.monthlyStudent()
        val inactive = fixtures.monthlyStudent()
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", inactive)
        val dropIn = fixtures.dropInStudent()
        record(active, teacher)
        record(inactive, teacher)

        val defaults = queries.findMonthlyPayers(null).map { it.studentId }
        val byId = queries.findMonthlyPayers(listOf(active, inactive, dropIn))

        assertThat(defaults).contains(active).doesNotContain(inactive, dropIn)
        assertThat(byId.map { it.studentId }).containsExactlyInAnyOrder(active, inactive)
        assertThat(byId.associate { it.studentId to it.account.paidPeriods }).containsValues(setOf(november))
        assertThat(queries.findMonthlyPayers(emptyList())).isEmpty()
    }

    @Test
    fun `RN11_dropInBookingsCarryWhetherTheyArePrepaid`() {
        val student = fixtures.dropInStudent()
        val slot = fixtures.slot()
        val paid = fixtures.booking(student, slot, type = "DROP_IN", date = LocalDate.of(2026, 12, 1))
        val unpaid = fixtures.booking(student, slot, type = "DROP_IN", date = LocalDate.of(2026, 12, 8))
        val cancelled = fixtures.booking(
            student, slot, type = "DROP_IN", status = "CANCELLED", cancellationReason = "STUDENT", date = LocalDate.of(2026, 12, 15),
        )
        recordDropIn(student, paid, teacher())

        val bookings = queries.findDropInBookings(student)

        assertThat(bookings.map { it.id }).containsExactly(paid, unpaid, cancelled)
        assertThat(bookings.map { it.prepaid }).containsExactly(true, false, false)
        assertThat(bookings.map { it.status }.last()).isEqualTo(BookingStatus.CANCELLED)
        assertThat(bookings.first().startTime.toString()).isEqualTo("18:00")
    }

    @Test
    fun `DI118_oneDropInBookingIsFoundOnlyForItsStudentAndType`() {
        val student = fixtures.dropInStudent()
        val other = fixtures.dropInStudent()
        val slot = fixtures.slot()
        val dropIn = fixtures.booking(student, slot, type = "DROP_IN")
        recordDropIn(student, dropIn, teacher())
        val monthly = fixtures.monthlyStudent()
        val fixed = fixtures.booking(monthly, slot)

        val found = queries.findDropInBooking(dropIn, student)

        assertThat(found?.id).isEqualTo(dropIn)
        assertThat(found?.prepaid).isTrue()
        assertThat(found?.startTime.toString()).isEqualTo("18:00")
        assertThat(found?.status).isEqualTo(BookingStatus.SCHEDULED)
        assertThat(queries.findDropInBooking(dropIn, other)).isNull()
        assertThat(queries.findDropInBooking(fixed, monthly)).isNull()
        assertThat(queries.findDropInBooking(Long.MAX_VALUE, student)).isNull()
    }

    @Test
    fun `DI115_paymentsArePagedByCursorAndFiltered`() {
        val teacher = teacher()
        val student = fixtures.monthlyStudent()
        val other = fixtures.monthlyStudent()
        val dropIn = fixtures.dropInStudent()
        val booking = fixtures.booking(dropIn, fixtures.slot(), type = "DROP_IN")
        val oct = record(student, teacher, YearMonth.of(2026, 10), paidOn = LocalDate.of(2026, 10, 5))
        val novFirst = record(student, teacher, paidOn = LocalDate.of(2026, 11, 5))
        val novSecond = record(student, teacher, paidOn = LocalDate.of(2026, 11, 5))
        val otherPayment = record(other, teacher, paidOn = LocalDate.of(2026, 11, 6))
        val dropInPayment = recordDropIn(dropIn, booking, teacher)
        val ids = setOf(oct.id, novFirst.id, novSecond.id)
        val mine = PaymentFilter(studentId = student)

        val firstPage = queries.findPage(mine, null, 2)
        val secondPage = queries.findPage(mine, firstPage.next, 2)

        assertThat(firstPage.items.map { it.id }).containsExactly(novSecond.id, novFirst.id)
        assertThat(firstPage.next).isEqualTo(PaymentCursor(LocalDate.of(2026, 11, 5), novFirst.id))
        assertThat(secondPage.items.map { it.id }).containsExactly(oct.id)
        assertThat(secondPage.next).isNull()
        assertThat(queries.findByStudent(student).map { it.id }.toSet()).isEqualTo(ids)
        assertThat(queries.findPage(PaymentFilter(studentId = student, period = YearMonth.of(2026, 10)), null, 10).items.map { it.id })
            .containsExactly(oct.id)
        assertThat(queries.findPage(PaymentFilter(studentId = other), null, 10).items.map { it.id })
            .containsExactly(otherPayment.id)
        val dropIns = queries.findPage(PaymentFilter(concept = PaymentConcept.DROP_IN_CLASS, studentId = dropIn), null, 10).items
        assertThat(dropIns.map { it.id }).containsExactly(dropInPayment.id)
        assertThat(dropIns.single().lessonDate).isEqualTo(LocalDate.of(2026, 12, 1))
        assertThat(dropIns.single().studentName).isEqualTo("Test")
    }

    @Test
    fun `DI111_payerSpansComeFromTheAudit`() {
        val student = fixtures.monthlyStudent(startDate = LocalDate.of(2026, 11, 1))
        fixtures.closedSpan(student, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 5, 31))
        fixtures.closedSpan(student, LocalDate.of(2026, 7, 1), LocalDate.of(2026, 8, 15))

        val payer = queries.findPayer(student)!!

        assertThat(payer.account.spans).containsExactly(
            MonthlySpan(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 5, 31)),
            MonthlySpan(LocalDate.of(2026, 7, 1), LocalDate.of(2026, 8, 15)),
            MonthlySpan(LocalDate.of(2026, 11, 1), null),
        )
    }

    @Test
    fun `DI122_aWithdrawnStudentHasOnlyItsClosedSpans`() {
        val student = fixtures.monthlyStudent(startDate = LocalDate.of(2026, 3, 1))
        fixtures.closedSpan(student, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 5, 31))
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", student)

        assertThat(queries.findPayer(student)!!.account.spans).containsExactly(MonthlySpan(LocalDate.of(2026, 3, 1), LocalDate.of(2026, 5, 31)))
    }

    @Test
    fun `DI174_activePayersIncludeDropInStudentsWithTheirClosedSpansAndLeaveOutInactiveOnes`() {
        val monthly = fixtures.monthlyStudent()
        val dropInWithPast = fixtures.dropInStudent()
        fixtures.closedSpan(dropInWithPast, LocalDate.of(2026, 3, 1), LocalDate.of(2026, 5, 31), enrollmentChange = true)
        val inactive = fixtures.monthlyStudent()
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", inactive)

        val all = queries.findActivePayers(null).associateBy { it.studentId }
        val byId = queries.findActivePayers(listOf(dropInWithPast, inactive))

        assertThat(all).containsKeys(monthly, dropInWithPast).doesNotContainKey(inactive)
        assertThat(all.getValue(dropInWithPast).account.spans).hasSize(1)
        assertThat(byId.map { it.studentId }).containsExactly(dropInWithPast)
        assertThat(queries.findActivePayers(emptyList())).isEmpty()
    }
}
