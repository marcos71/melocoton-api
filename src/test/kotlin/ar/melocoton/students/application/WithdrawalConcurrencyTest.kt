package ar.melocoton.students.application

import ar.melocoton.auth.application.port.UserAccountRepository
import ar.melocoton.bookings.application.BookDropInClass
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.makeups.application.ResolveMakeupRequest
import ar.melocoton.makeups.application.StudentBusyDates
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.RecordPayment
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.application.port.PaymentRepository
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import ar.melocoton.payments.domain.PaymentRequest
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.application.port.AfterCommit
import ar.melocoton.shared.assertOnlyBusinessFailures
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.shared.inOwnTransaction
import ar.melocoton.shared.runConcurrently
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.WithdrawalAlreadyRequested
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * Withdrawals racing the bookings and requests of the same student (RF-20, RF-21, RF-22), against the real database
 * and committing as in production. Lessons are in 2007, so these rows never meet the other tests'; the API role
 * cannot delete, so every test deactivates its slots at the end. The use cases are built by hand with a fixed clock,
 * and each call runs in its own transaction.
 */
@SpringBootTest
class WithdrawalConcurrencyTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val studentQueries: StudentQueries,
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val requestQueries: MakeupRequestQueries,
    @Autowired private val withdrawalRequests: WithdrawalRequestRepository,
    @Autowired private val audit: StudentAuditRepository,
    @Autowired private val payments: PaymentQueries,
    @Autowired private val paymentRepository: PaymentRepository,
    @Autowired private val accounts: UserAccountRepository,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val transactions: PlatformTransactionManager,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2007, 5, 8)
    private val laterLessonDate = LocalDate.of(2007, 5, 15)
    private val monthStart = LocalDate.of(2007, 1, 1)
    private val clock = Clock.fixed(LocalDateTime.of(2007, 5, 2, 12, 0).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)
    private val withdraw = WithdrawStudent(
        students, studentQueries, slots, bookings, requests, withdrawalRequests, audit, payments, settings, clock,
    )
    private val cancelRequest = CancelWithdrawalRequest(students, withdrawalRequests, clock)
    private val requestWithdrawal = RequestWithdrawal(students, withdrawalRequests, clock)

    private fun inTransaction(block: () -> Unit) = inOwnTransaction(transactions, block)

    private fun <T> withSlots(count: Int, block: (List<Long>) -> T): T {
        val slotIds = List(count) { fixtures.slot() }
        try {
            return block(slotIds)
        } finally {
            slotIds.forEach { jdbc.update("UPDATE slot SET active = false WHERE id = ?", it) }
        }
    }

    private fun scheduledBookings(studentId: Long) = jdbc.queryForObject(
        "SELECT count(*) FROM booking WHERE student_id = ? AND status = 'SCHEDULED'", Int::class.java, studentId,
    )!!

    private fun pendingRequest(studentId: Long): Long = jdbc.queryForObject(
        """INSERT INTO withdrawal_request (student_id, status, created_by, created_at)
           VALUES (?, 'PENDING', ?, now()) RETURNING id""",
        Long::class.javaObjectType, studentId, studentId,
    )!!

    @Test
    fun `RF22_withdrawalRacingAMakeupApproval_noScheduledBookingSurvives`() {
        val resolve = ResolveMakeupRequest(
            students, slots, bookings, closures, requests, requestQueries, accounts, settings, StudentBusyDates(bookings, slots, closures),
            { }, AfterCommit { it() }, clock,
        )
        repeat(3) {
            withSlots(2) { (own, target) ->
                val student = fixtures.monthlyStudent(own, startDate = monthStart)
                fixtures.booking(student, own, date = laterLessonDate)
                val absence = fixtures.booking(student, own, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2007, 4, 10))
                val request = fixtures.makeupRequest(student, absence, target, targetDate = lessonDate)
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    listOf(inTransaction { withdraw.withdraw(student, null, actor) }, inTransaction { resolve.approve(request, actor) }),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.first().isSuccess).describedAs("outcomes: %s", outcomes).isTrue()
                assertThat(scheduledBookings(student)).isZero()
            }
        }
    }

    @Test
    fun `RF22_withdrawalRacingADropInBooking_noScheduledBookingSurvives`() {
        val book = BookDropInClass(students, slots, bookings, closures, settings, payments, clock)
        repeat(3) {
            withSlots(1) { (slot) ->
                val student = fixtures.dropInStudent()
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    listOf(inTransaction { withdraw.withdraw(student, null, actor) }, inTransaction { book.book(student, slot, lessonDate) }),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.first().isSuccess).describedAs("outcomes: %s", outcomes).isTrue()
                assertThat(scheduledBookings(student)).isZero()
            }
        }
    }

    @Test
    fun `RF20_twoConcurrentRequests_onlyOneIsCreated`() {
        repeat(3) {
            withSlots(1) { (slot) ->
                val student = fixtures.monthlyStudent(slot, startDate = monthStart)

                val outcomes = runConcurrently(List(2) { inTransaction { requestWithdrawal.request(student, null) } })

                assertThat(outcomes.count { it.isSuccess }).describedAs("outcomes: %s", outcomes).isEqualTo(1)
                assertThat(outcomes.single { it.isFailure }.exceptionOrNull()).isInstanceOf(WithdrawalAlreadyRequested::class.java)
                assertThat(
                    jdbc.queryForObject("SELECT count(*) FROM withdrawal_request WHERE student_id = ? AND status = 'PENDING'", Int::class.java, student),
                ).isEqualTo(1)
            }
        }
    }

    @Test
    fun `RF21_applyRacingTheStudentsCancel_exactlyOneWins`() {
        repeat(3) {
            withSlots(1) { (slot) ->
                val student = fixtures.monthlyStudent(slot, startDate = monthStart)
                fixtures.booking(student, slot, date = lessonDate)
                val request = pendingRequest(student)
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    listOf(inTransaction { withdraw.applyRequest(request, actor) }, inTransaction { cancelRequest.cancel(student, request) }),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.count { it.isSuccess }).describedAs("outcomes: %s", outcomes).isEqualTo(1)
                val status = jdbc.queryForObject("SELECT status FROM withdrawal_request WHERE id = ?", String::class.java, request)
                val active = jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, student)
                assertThat(status to active).isIn("APPLIED" to false, "CANCELLED" to true)
            }
        }
    }

    @Test
    fun `DI187_paymentAndWithdrawalConcurrently_neverAPaidMonthWithAnImmediateWithdrawal`() {
        val recordPayment = RecordPayment(students, paymentRepository, payments, settings, clock)
        val currentMonth = PaymentRequest(
            0, PaymentConcept.MONTHLY_FEE, YearMonth.of(2007, 5), null, 45000, LocalDate.of(2007, 5, 2), PaymentMethod.CASH,
        )
        repeat(3) {
            withSlots(1) { (slot) ->
                val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2007, 5, 1))
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    listOf(
                        inTransaction { withdraw.withdraw(student, null, actor) },
                        inTransaction { recordPayment.record(currentMonth.copy(studentId = student), confirmDuplicate = false, recordedBy = actor) },
                    ),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.first().isSuccess).describedAs("outcomes: %s", outcomes).isTrue()
                val active = jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, student)
                val scheduled = jdbc.queryForObject("SELECT withdrawal_effective_date FROM student WHERE user_id = ?", LocalDate::class.java, student)
                val payment = jdbc.queryForObject("SELECT count(*) FROM payment WHERE student_id = ?", Int::class.java, student)
                // A: withdrawn now and the payment refused; B: payment recorded and the withdrawal scheduled. Never both immediate and paid.
                assertThat(Triple(active, scheduled, payment))
                    .describedAs("outcomes: %s", outcomes)
                    .isIn(Triple(false, null, 0), Triple(true, LocalDate.of(2007, 6, 1), 1))
                // The date is a committed leftover that the job tests must not find due.
                jdbc.update("UPDATE student SET withdrawal_effective_date = NULL WHERE user_id = ?", student)
            }
        }
    }
}
