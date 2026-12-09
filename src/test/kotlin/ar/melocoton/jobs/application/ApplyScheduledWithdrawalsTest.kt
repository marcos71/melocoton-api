package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * The daily application of scheduled withdrawals against the test database (RN-21, D-35, DI-187); each test is rolled
 * back, so the job's own transactions join the test one. The withdrawal is scheduled for 2026-12-01.
 */
@SpringBootTest
@Transactional
class ApplyScheduledWithdrawalsTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val makeupRequests: MakeupRequestRepository,
    @Autowired private val audit: StudentAuditRepository,
    @Autowired private val transactions: TransactionRunner,
    @Autowired private val payments: PaymentQueries,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val effectiveDate = LocalDate.of(2026, 12, 1)
    private val startDate = LocalDate.of(2026, 10, 1)

    private fun jobOn(day: LocalDate, hour: Int = 0) = ApplyScheduledWithdrawals(
        students, slots, bookings, makeupRequests, audit, transactions,
        Clock.fixed(LocalDateTime.of(day, java.time.LocalTime.of(hour, 5)).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE),
    )

    /** A monthly student with a fixed slot, up to date until November, whose withdrawal is scheduled for 1 December. */
    private fun scheduledStudent(): Long {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = startDate)
        fixtures.monthlyFeePayment(student, YearMonth.of(2026, 10))
        fixtures.monthlyFeePayment(student, YearMonth.of(2026, 11))
        jdbc.update("UPDATE student SET withdrawal_effective_date = ? WHERE user_id = ?", effectiveDate, student)
        return student
    }

    private fun auditRows(student: Long) = jdbc.queryForList("SELECT * FROM student_audit WHERE student_id = ?", student)

    private fun active(student: Long) = jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, student)

    @Test
    fun `RN21_DI187_jobAppliesDueWithdrawal`() {
        val student = scheduledStudent()
        val slot = jdbc.queryForObject("SELECT fixed_slot_id FROM student WHERE user_id = ?", Long::class.java, student)!!
        val straggler = fixtures.booking(student, slot, date = LocalDate.of(2026, 12, 8))
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 27))
        val request = fixtures.makeupRequest(student, absence, slot, targetDate = LocalDate.of(2026, 12, 15))

        val result = jobOn(effectiveDate).apply()

        assertThat(result.affected).isGreaterThanOrEqualTo(1)
        assertThat(active(student)).isFalse()
        val row = jdbc.queryForMap("SELECT fixed_slot_id, withdrawal_effective_date FROM student WHERE user_id = ?", student)
        assertThat(row["fixed_slot_id"]).isNull()
        assertThat(row["withdrawal_effective_date"]).isNull()
        val audit = auditRows(student).single()
        assertThat(audit["event"]).isEqualTo("WITHDRAWAL")
        assertThat(audit["user_id"]).isNull()
        assertThat(audit["closed_span_start"].toString()).isEqualTo("2026-10-01")
        assertThat(audit["closed_span_end"].toString()).isEqualTo("2026-11-30")
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, straggler)).isEqualTo("CANCELLED")
        val requestRow = jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", request)
        assertThat(requestRow).containsEntry("status", "CANCELLED").containsEntry("close_reason", "WITHDRAWAL")
    }

    @Test
    fun `RN21_DI187_jobBeforeEffectiveDateDoesNothing`() {
        val student = scheduledStudent()

        jobOn(LocalDate.of(2026, 11, 30), hour = 23).apply()

        assertThat(active(student)).isTrue()
        assertThat(auditRows(student)).isEmpty()
        assertThat(jdbc.queryForObject("SELECT withdrawal_effective_date FROM student WHERE user_id = ?", LocalDate::class.java, student))
            .isEqualTo(effectiveDate)
    }

    @Test
    fun `RN21_D35_jobIsIdempotent`() {
        val student = scheduledStudent()
        val job = jobOn(effectiveDate)
        job.apply()

        val second = job.apply()

        assertThat(second.affected).isZero()
        assertThat(auditRows(student)).hasSize(1)
    }

    @Test
    fun `RN21_DI187_lateRunClosesTheSameSpanAndNextMonthIsNotOwed`() {
        val student = scheduledStudent()
        val lateRun = LocalDate.of(2026, 12, 15)

        jobOn(lateRun).apply()

        val audit = auditRows(student).single()
        assertThat(audit["closed_span_end"].toString()).isEqualTo("2026-11-30")
        // On the 15th December would be owed (the due day is the 10th) if the span had not ended on 30 November.
        val standing = checkNotNull(payments.findPayer(student)).standing(paymentDueDay = 10, today = lateRun)
        assertThat(standing?.owedMonths.orEmpty()).isEmpty()
    }
}
