package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * The rolling window when the timer runs late or misses a night (DI-201, RF-64). Rolled back. Everything is in
 * 2005, so the bookings other tests committed are never touched: their students start in 2026 and the window ends
 * before that.
 *
 * The window ends on the last day of the month of `today + 60 days` (DI-42): from 2005-12-02 it ends on 2006-01-31,
 * and from 2005-12-03 on 2006-02-28.
 */
@SpringBootTest
@Transactional
class ExtendFixedBookingWindowTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lastNightOfTheOldWindow = LocalDate.of(2005, 12, 2)
    private val slotDay = DayOfWeek.TUESDAY

    private fun extendAt(day: LocalDate, time: LocalTime) = ExtendFixedBookingWindow(
        students, slots, bookings, closures, settings,
        Clock.fixed(LocalDateTime.of(day, time).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE),
    ).extend()

    private fun studentInTuesdaySlot() = fixtures.monthlyStudent(fixtures.slot(), startDate = LocalDate.of(2005, 1, 1))

    private fun lessonDatesOf(studentId: Long): List<LocalDate> = jdbc.queryForList(
        "SELECT lesson_date FROM booking WHERE student_id = ? ORDER BY lesson_date", LocalDate::class.java, studentId,
    ).filterNotNull()

    @Test
    fun `DI201 extend-rolling-window at 00_30 covers up to the window end of the new day`() {
        val student = studentInTuesdaySlot()
        val newDay = lastNightOfTheOldWindow.plusDays(1)

        extendAt(newDay, LocalTime.of(0, 30))

        val dates = lessonDatesOf(student)
        assertThat(dates.first()).isEqualTo(LocalDate.of(2005, 12, 6))
        assertThat(dates.last()).isEqualTo(LocalDate.of(2006, 2, 28))
        assertThat(dates).allSatisfy { assertThat(it.dayOfWeek).isEqualTo(slotDay) }
    }

    @Test
    fun `DI201 a missed night is made up by the next run without gaps or duplicates`() {
        val student = studentInTuesdaySlot()
        extendAt(lastNightOfTheOldWindow, LocalTime.of(23, 59))
        assertThat(lessonDatesOf(student).last()).isEqualTo(LocalDate.of(2006, 1, 31))

        val afterTheMissedNight = extendAt(lastNightOfTheOldWindow.plusDays(2), LocalTime.of(0, 30))
        val again = extendAt(lastNightOfTheOldWindow.plusDays(2), LocalTime.of(0, 45))

        val dates = lessonDatesOf(student)
        val everyTuesday = generateSequence(LocalDate.of(2005, 12, 6)) { it.plusWeeks(1) }
            .takeWhile { it <= LocalDate.of(2006, 2, 28).with(TemporalAdjusters.previousOrSame(slotDay)) }.toList()
        assertThat(afterTheMissedNight.affected).isEqualTo(4)
        assertThat(again.affected).isZero()
        assertThat(dates).containsExactlyElementsOf(everyTuesday)
    }
}
