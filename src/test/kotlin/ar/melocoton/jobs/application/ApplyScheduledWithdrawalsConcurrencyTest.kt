package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.shared.assertOnlyBusinessFailures
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.shared.inOwnTransaction
import ar.melocoton.shared.runConcurrently
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.CancelScheduledWithdrawal
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.StudentRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

/**
 * The job racing itself, the lead teacher's undo and the rolling window (RN-21, D-35, DI-187), against the real
 * database and committing as in production. The effective date is in 2008 so these rows never meet the other tests';
 * the API role cannot delete, so each test deactivates its slot at the end. Each call runs in its own transaction.
 */
@SpringBootTest
class ApplyScheduledWithdrawalsConcurrencyTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val studentQueries: StudentQueries,
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val makeupRequests: MakeupRequestRepository,
    @Autowired private val audit: StudentAuditRepository,
    @Autowired private val payments: PaymentQueries,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val runner: TransactionRunner,
    @Autowired private val transactions: PlatformTransactionManager,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val effectiveDate = LocalDate.of(2008, 4, 1)
    private val clock = Clock.fixed(LocalDateTime.of(effectiveDate, java.time.LocalTime.NOON).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)
    private val job = ApplyScheduledWithdrawals(students, slots, bookings, makeupRequests, audit, runner, clock)
    private val cancelSchedule = CancelScheduledWithdrawal(students, studentQueries, slots, bookings, closures, audit, payments, settings, clock)
    private val extendWindow = ExtendFixedBookingWindow(students, slots, bookings, closures, settings, clock)

    private fun <T> withScheduledStudent(block: (student: Long) -> T): T {
        val slot = fixtures.slot()
        try {
            val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2008, 1, 1))
            jdbc.update("UPDATE student SET withdrawal_effective_date = ? WHERE user_id = ?", effectiveDate, student)
            return block(student)
        } finally {
            jdbc.update("UPDATE slot SET active = false WHERE id = ?", slot)
        }
    }

    private fun active(student: Long) = jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, student)

    private fun withdrawalRows(student: Long) =
        jdbc.queryForObject("SELECT count(*) FROM student_audit WHERE student_id = ? AND event = 'WITHDRAWAL'", Int::class.java, student)

    @Test
    fun `DI187_twoJobRunsConcurrently_oneWithdrawal`() {
        repeat(3) {
            withScheduledStudent { student ->
                val affected = AtomicInteger()

                val outcomes = runConcurrently(List(2) { { affected.addAndGet(job.apply().affected); Unit } })

                assertThat(outcomes.all { it.isSuccess }).describedAs("outcomes: %s", outcomes).isTrue()
                assertThat(affected.get()).isEqualTo(1)
                assertThat(withdrawalRows(student)).isEqualTo(1)
                assertThat(active(student)).isFalse()
            }
        }
    }

    @Test
    fun `DI187_jobAndCancelScheduleConcurrently_exactlyOneWins`() {
        val actor = fixtures.user("LEAD_TEACHER")
        repeat(3) {
            withScheduledStudent { student ->
                val affected = AtomicInteger()

                val outcomes = runConcurrently(
                    listOf(
                        { affected.addAndGet(job.apply().affected); Unit },
                        inOwnTransaction(transactions) { cancelSchedule.cancel(student, actor) },
                    ),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.first().isSuccess).describedAs("outcomes: %s", outcomes).isTrue()
                val scheduled = jdbc.queryForObject("SELECT withdrawal_effective_date FROM student WHERE user_id = ?", LocalDate::class.java, student)
                if (active(student) == false) {
                    assertThat(outcomes[1].isFailure).describedAs("the job won, so the undo is refused: %s", outcomes).isTrue()
                    assertThat(affected.get()).isEqualTo(1)
                } else {
                    assertThat(scheduled).describedAs("the undo won: %s", outcomes).isNull()
                    assertThat(outcomes[1].isSuccess).isTrue()
                    assertThat(affected.get()).isZero()
                }
            }
        }
    }

    @Test
    fun `DI187_jobAndExtendFixedBookingWindow_noDeadlock`() {
        repeat(3) {
            withScheduledStudent { student ->
                val outcomes = runConcurrently(
                    listOf({ job.apply(); Unit }, inOwnTransaction(transactions) { extendWindow.extend() }),
                )

                assertThat(outcomes.all { it.isSuccess }).describedAs("outcomes: %s", outcomes).isTrue()
                assertThat(active(student)).isFalse()
            }
        }
    }
}
