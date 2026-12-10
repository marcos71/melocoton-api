package ar.melocoton.bookings.application

import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.jobs.application.ExtendFixedBookingWindow
import ar.melocoton.schema.SchemaFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate

/** The rolling window does not generate fixed bookings from the effective date of a scheduled withdrawal (DI-187). Rolled back. */
@SpringBootTest
@Transactional
@Import(FixedClockTestConfig::class)
class ScheduledWithdrawalGenerationTest(
    @Autowired private val extend: ExtendFixedBookingWindow,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val effectiveDate = LocalDate.of(2026, 12, 1)

    private fun lessonDatesOf(studentId: Long): List<LocalDate> = jdbc.queryForList(
        "SELECT lesson_date FROM booking WHERE student_id = ? AND status <> 'CANCELLED' ORDER BY lesson_date",
        LocalDate::class.java, studentId,
    ).filterNotNull()

    @Test
    fun `DI187_fixedGenerationStopsBeforeEffectiveDate`() {
        val slot = fixtures.slot()
        val scheduled = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val regular = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        jdbc.update("UPDATE student SET withdrawal_effective_date = ? WHERE user_id = ?", effectiveDate, scheduled)

        extend.extend()

        val scheduledDates = lessonDatesOf(scheduled)
        assertThat(scheduledDates).isNotEmpty().allSatisfy { assertThat(it).isBefore(effectiveDate) }
        assertThat(lessonDatesOf(regular)).anySatisfy { assertThat(it).isAfterOrEqualTo(effectiveDate) }
    }

    @Test
    fun `DI187_aStudentWhoseEffectiveDateHasPassedGetsNothing`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        jdbc.update("UPDATE student SET withdrawal_effective_date = ? WHERE user_id = ?", LocalDate.of(2026, 11, 1), student)

        extend.extend()

        assertThat(lessonDatesOf(student)).isEmpty()
    }
}
