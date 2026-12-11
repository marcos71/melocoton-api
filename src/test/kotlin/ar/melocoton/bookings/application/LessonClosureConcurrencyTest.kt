package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureQueries
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.LessonAlreadyClosed
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.assertOnlyBusinessFailures
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.shared.inOwnTransaction
import ar.melocoton.shared.runConcurrently
import ar.melocoton.slots.application.port.SlotRepository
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

/**
 * Closing a lesson racing a drop-in booking and another closing (CU-19, RF-51, D-43), against the real database and
 * committing as in production. The lesson is in 2007, so these rows never meet the other tests'; the API role cannot
 * delete, so every test deactivates its slot at the end. The use cases are built by hand, each call in its own transaction.
 */
@SpringBootTest
class LessonClosureConcurrencyTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val closureQueries: LessonClosureQueries,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val payments: PaymentQueries,
    @Autowired private val transactions: PlatformTransactionManager,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2007, 5, 8)
    private val clock = Clock.fixed(LocalDateTime.of(2007, 5, 2, 12, 0).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)
    private val closeLesson = CloseLesson(slots, students, bookings, requests, closures, closureQueries, settings, clock)
    private val bookDropIn = BookDropInClass(students, slots, bookings, closures, settings, payments, clock)

    private fun <T> withSlot(block: (Long) -> T): T {
        val slot = fixtures.slot()
        try {
            return block(slot)
        } finally {
            jdbc.update("UPDATE slot SET active = false WHERE id = ?", slot)
        }
    }

    private fun scheduledOnLesson(slot: Long) = jdbc.queryForObject(
        "SELECT count(*) FROM booking WHERE slot_id = ? AND lesson_date = ? AND status = 'SCHEDULED'", Int::class.java, slot, lessonDate,
    )!!

    @Test
    fun `CP14_closeAndDropInBookingRace`() {
        repeat(5) {
            withSlot { slot ->
                val dropIn = fixtures.dropInStudent()
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    listOf(
                        inOwnTransaction(transactions) { closeLesson.close(slot, lessonDate, "Feriado", actor) },
                        inOwnTransaction(transactions) { bookDropIn.book(dropIn, slot, lessonDate) },
                    ),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.first().isSuccess).describedAs("outcomes: %s", outcomes).isTrue()
                outcomes[1].exceptionOrNull()?.let { assertThat(it).isInstanceOf(LessonAlreadyClosed::class.java) }
                assertThat(scheduledOnLesson(slot)).describedAs("a scheduled booking in a closed lesson").isZero()
                assertThat(jdbc.queryForObject("SELECT count(*) FROM lesson_closure WHERE slot_id = ?", Int::class.java, slot)).isEqualTo(1)
            }
        }
    }

    @Test
    fun `CU19_1b_twoClosesOfTheSameLesson`() {
        repeat(5) {
            withSlot { slot ->
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    List(2) { inOwnTransaction(transactions) { closeLesson.close(slot, lessonDate, "Feriado", actor) } },
                )

                assertThat(outcomes.count { it.isSuccess }).describedAs("outcomes: %s", outcomes).isEqualTo(1)
                assertThat(outcomes.mapNotNull { it.exceptionOrNull() }.single()).isInstanceOf(LessonAlreadyClosed::class.java)
                assertThat(jdbc.queryForObject("SELECT count(*) FROM lesson_closure WHERE slot_id = ?", Int::class.java, slot)).isEqualTo(1)
            }
        }
    }
}
