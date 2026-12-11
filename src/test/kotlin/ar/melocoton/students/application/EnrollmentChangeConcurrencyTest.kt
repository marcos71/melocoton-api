package ar.melocoton.students.application

import ar.melocoton.bookings.application.BookDropInClass
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.assertOnlyBusinessFailures
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.shared.inOwnTransaction
import ar.melocoton.shared.runConcurrently
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.EnrollmentType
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
 * An enrollment change racing a booking of the same student (RF-05, D-26, DI-136), against the real database and
 * committing as in production. Lessons are in 2007, so these rows never meet the other tests'; the API role cannot
 * delete, so every test deactivates its slots at the end.
 */
@SpringBootTest
class EnrollmentChangeConcurrencyTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val studentQueries: StudentQueries,
    @Autowired private val withdrawalRequests: WithdrawalRequestRepository,
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val audit: StudentAuditRepository,
    @Autowired private val payments: PaymentQueries,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val transactions: PlatformTransactionManager,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2007, 5, 8)
    private val clock = Clock.fixed(LocalDateTime.of(2007, 5, 2, 12, 0).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)
    private val change = ChangeEnrollmentType(students, studentQueries, withdrawalRequests, slots, bookings, requests, audit, payments, settings, clock)
    private val book = BookDropInClass(students, slots, bookings, closures, settings, payments, clock)

    private fun inTransaction(block: () -> Unit) = inOwnTransaction(transactions, block)

    private fun scheduledBookings(studentId: Long) = jdbc.queryForObject(
        "SELECT count(*) FROM booking WHERE student_id = ? AND status = 'SCHEDULED'", Int::class.java, studentId,
    )!!

    @Test
    fun `RF05_changeToMonthlyRacingADropInBooking_noScheduledDropInSurvives`() {
        repeat(3) {
            val slot = fixtures.slot()
            try {
                val student = fixtures.dropInStudent()
                val actor = fixtures.user("LEAD_TEACHER")

                val outcomes = runConcurrently(
                    listOf(
                        inTransaction { change.change(student, EnrollmentType.MONTHLY, actor) },
                        inTransaction { book.book(student, slot, lessonDate) },
                    ),
                )

                assertOnlyBusinessFailures(outcomes)
                assertThat(outcomes.first().isSuccess).describedAs("outcomes: %s", outcomes).isTrue()
                assertThat(scheduledBookings(student)).isZero()
                assertThat(
                    jdbc.queryForObject("SELECT enrollment_type FROM student WHERE user_id = ?", String::class.java, student),
                ).isEqualTo("MONTHLY")
            } finally {
                jdbc.update("UPDATE slot SET active = false WHERE id = ?", slot)
            }
        }
    }
}
