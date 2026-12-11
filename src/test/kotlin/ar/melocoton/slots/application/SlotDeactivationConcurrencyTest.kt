package ar.melocoton.slots.application

import ar.melocoton.auth.application.port.UserAccountRepository
import ar.melocoton.bookings.application.AssignFixedSlot
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.makeups.application.ResolveMakeupRequest
import ar.melocoton.makeups.application.StudentBusyDates
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.application.port.AfterCommit
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.shared.assertOnlyBusinessFailures
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.shared.inOwnTransaction
import ar.melocoton.shared.runConcurrently
import ar.melocoton.slots.application.port.SlotDeactivationQueries
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Deactivating a slot racing the operations that would leave something in it (RF-06, D-26, DI-61), against the real
 * database and committing as in production. Lessons are in 2007, so these rows never meet the other tests'; the API
 * role cannot delete, so every test deactivates its slots at the end. [DeactivateSlot] runs outside any transaction,
 * as in production, so its two transactions are real; the other use cases are built by hand, each in its own.
 */
@SpringBootTest
class SlotDeactivationConcurrencyTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val withdrawalRequests: WithdrawalRequestRepository,
    @Autowired private val audit: StudentAuditRepository,
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val requestQueries: MakeupRequestQueries,
    @Autowired private val accounts: UserAccountRepository,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val payments: PaymentQueries,
    @Autowired private val deactivationQueries: SlotDeactivationQueries,
    @Autowired private val transactionRunner: TransactionRunner,
    @Autowired private val transactions: PlatformTransactionManager,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2007, 5, 8)
    private val monthStart = LocalDate.of(2007, 1, 1)
    private val clock = Clock.fixed(LocalDateTime.of(2007, 5, 2, 12, 0).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)
    private val deactivate = DeactivateSlot(slots, students, withdrawalRequests, audit, bookings, requests, deactivationQueries, transactionRunner, clock)

    private fun <T> withSlots(count: Int, block: (List<Long>) -> T): T {
        val slotIds = List(count) { fixtures.slot() }
        try {
            return block(slotIds)
        } finally {
            slotIds.forEach { jdbc.update("UPDATE slot SET active = false WHERE id = ?", it) }
        }
    }

    @Test
    fun `RF06_deactivationRacingAFixedSlotAssignment_noStudentKeepsTheInactiveSlot`() {
        val assign = AssignFixedSlot(students, slots, bookings, closures, settings, payments, clock)
        repeat(3) {
            withSlots(1) { (slot) ->
                fixtures.monthlyStudent(slot, startDate = monthStart)
                val newcomer = fixtures.monthlyStudent(startDate = monthStart)
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    listOf({ deactivate.deactivate(slot, actor); Unit }, inOwnTransaction(transactions) { assign.assign(newcomer, slot) }),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.first().isSuccess).describedAs("outcomes: %s", outcomes).isTrue()
                assertThat(jdbc.queryForObject("SELECT count(*) FROM student WHERE fixed_slot_id = ?", Int::class.java, slot)).isZero()
            }
        }
    }

    @Test
    fun `RF06_deactivationRacingAMakeupApproval_noScheduledMakeupInTheInactiveSlot`() {
        val resolve = ResolveMakeupRequest(
            students, slots, bookings, closures, requests, requestQueries, accounts, settings, StudentBusyDates(bookings, slots, closures),
            { }, AfterCommit { it() }, clock,
        )
        repeat(3) {
            withSlots(2) { (own, target) ->
                val student = fixtures.monthlyStudent(own, startDate = monthStart)
                val absence = fixtures.booking(student, own, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2007, 4, 10))
                val request = fixtures.makeupRequest(student, absence, target, targetDate = lessonDate)
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    listOf({ deactivate.deactivate(target, actor); Unit }, inOwnTransaction(transactions) { resolve.approve(request, actor) }),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.first().isSuccess).describedAs("outcomes: %s", outcomes).isTrue()
                assertThat(
                    jdbc.queryForObject(
                        "SELECT count(*) FROM booking WHERE slot_id = ? AND type = 'MAKEUP' AND status = 'SCHEDULED'", Int::class.java, target,
                    ),
                ).isZero()
            }
        }
    }
}
