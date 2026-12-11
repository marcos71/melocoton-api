package ar.melocoton.makeups.application

import ar.melocoton.auth.application.port.UserAccountRepository
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.BookingStatusConflict
import ar.melocoton.bookings.domain.CapacityFull
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequestStatusConflict
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.application.port.AfterCommit
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Resolving make-up requests under concurrency, as in production: each call commits on its own, so the test is not
 * wrapped in a test transaction. The lessons are in 2007, so these rows never meet the other tests'. Every test
 * deactivates its slot at the end because the API role cannot delete.
 */
@SpringBootTest
class ResolveMakeupRequestConcurrencyTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val queries: MakeupRequestQueries,
    @Autowired private val accounts: UserAccountRepository,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val eligibility: AbsenceEligibility,
    @Autowired private val transactions: PlatformTransactionManager,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2007, 5, 8)
    private val clock = Clock.fixed(LocalDateTime.of(2007, 5, 2, 12, 0).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)
    private val busyDates = StudentBusyDates(bookings, slots, closures)
    private val resolve = ResolveMakeupRequest(
        students, slots, bookings, closures, requests, queries, accounts, settings, busyDates, { }, AfterCommit { it() }, clock,
    )
    private val requestMakeup = RequestMakeup(students, slots, bookings, closures, requests, queries, settings, eligibility, busyDates, clock)

    private fun concurrently(tasks: List<() -> Unit>): List<Result<Unit>> {
        val barrier = CyclicBarrier(tasks.size)
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            return tasks.map { task ->
                pool.submit<Result<Unit>> {
                    barrier.await()
                    runCatching { TransactionTemplate(transactions).execute { task() } }.map { }
                }
            }.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdown()
        }
    }

    private fun pendingRequestOn(slotId: Long): Long {
        val student = fixtures.monthlyStudent(slotId)
        val absence = fixtures.booking(student, slotId, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2007, 4, 10))
        return fixtures.makeupRequest(student, absence, slotId, targetDate = lessonDate)
    }

    private fun makeupBookings(slotId: Long) = jdbc.queryForObject(
        "SELECT count(*) FROM booking WHERE slot_id = ? AND type = 'MAKEUP' AND lesson_date = ?", Int::class.java, slotId, lessonDate,
    )!!

    private fun <T> withSlot(block: (slotId: Long) -> T): T {
        val slotId = fixtures.slot()
        try {
            return block(slotId)
        } finally {
            jdbc.update("UPDATE slot SET active = false WHERE id = ?", slotId)
        }
    }

    @Test
    fun `RF11_twoApprovalsForTheLastSpot`() {
        repeat(3) {
            withSlot { slotId ->
                repeat(11) { fixtures.booking(fixtures.monthlyStudent(slotId), slotId, date = lessonDate) }
                val first = pendingRequestOn(slotId)
                val second = pendingRequestOn(slotId)
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = concurrently(listOf({ resolve.approve(first, actor) }, { resolve.approve(second, actor) }))

                assertThat(outcomes.count { it.isSuccess }).describedAs("outcomes: %s", outcomes).isEqualTo(1)
                assertThat(outcomes.single { it.isFailure }.exceptionOrNull()).isInstanceOf(CapacityFull::class.java)
                assertThat(makeupBookings(slotId)).isEqualTo(1)
            }
        }
    }

    @Test
    fun `DI142_approveAndCancelOfTheSameRequestAtOnce`() {
        repeat(3) {
            withSlot { slotId ->
                val request = pendingRequestOn(slotId)
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = concurrently(
                    listOf({ resolve.approve(request, actor) }, { requestMakeup.cancelForStudent(request, actor) }),
                )

                assertThat(outcomes.count { it.isSuccess }).describedAs("outcomes: %s", outcomes).isEqualTo(1)
                assertThat(outcomes.single { it.isFailure }.exceptionOrNull()).isInstanceOf(MakeupRequestStatusConflict::class.java)
                val status = jdbc.queryForObject("SELECT status FROM makeup_request WHERE id = ?", String::class.java, request)
                assertThat(status to makeupBookings(slotId)).isIn("APPROVED" to 1, "CANCELLED" to 0)
            }
        }
    }

    @Test
    fun `DI142_twoAcceptsOfTheSameCounterProposal`() {
        val respond = RespondToCounterProposal(students, slots, bookings, closures, requests, queries, busyDates, clock)
        repeat(3) {
            withSlot { slotId ->
                val student = fixtures.monthlyStudent(slotId)
                val absence = fixtures.booking(student, slotId, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2007, 4, 10))
                val request = fixtures.makeupRequest(
                    student, absence, slotId, status = "COUNTER_PROPOSED", targetDate = lessonDate,
                    proposedSlotId = slotId, proposedDate = lessonDate, expiresAt = OffsetDateTime.now().plusDays(1),
                )

                val outcomes = concurrently(listOf({ respond.accept(student, request) }, { respond.accept(student, request) }))

                assertThat(outcomes.count { it.isSuccess }).describedAs("outcomes: %s", outcomes).isEqualTo(1)
                assertThat(outcomes.single { it.isFailure }.exceptionOrNull()).isInstanceOf(MakeupRequestStatusConflict::class.java)
                assertThat(makeupBookings(slotId)).isEqualTo(1)
            }
        }
    }

    @Test
    fun `RF18_twoCancellationsOfTheSameMakeup`() {
        val cancel = CancelMakeup(students, slots, bookings, requests, clock)
        repeat(3) {
            withSlot { slotId ->
                val student = fixtures.monthlyStudent(slotId)
                val absence = fixtures.booking(student, slotId, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2007, 4, 10))
                val makeup = fixtures.booking(student, slotId, type = "MAKEUP", originalBookingId = absence, date = lessonDate)
                fixtures.makeupRequest(student, absence, slotId, status = "APPROVED", makeupBookingId = makeup, targetDate = lessonDate)

                val outcomes = concurrently(
                    listOf({ cancel.cancelOwn(student, makeup, false) }, { cancel.cancelAsTeacher(makeup, false) }),
                )

                assertThat(outcomes.count { it.isSuccess }).describedAs("outcomes: %s", outcomes).isEqualTo(1)
                assertThat(outcomes.single { it.isFailure }.exceptionOrNull()).isInstanceOf(BookingStatusConflict::class.java)
                assertThat(makeupBookings(slotId)).isEqualTo(1)
                val status = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, makeup)
                assertThat(status).isEqualTo("CANCELLED")
            }
        }
    }
}
