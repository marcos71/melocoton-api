package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.RecordLateAttendance
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.WorkshopTime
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
import java.time.LocalTime

/**
 * The 23:59 close against the test database; each test is rolled back. The lessons are in 2005, so the
 * bulk update cannot touch rows other tests committed.
 */
@SpringBootTest
@Transactional
class CloseAttendanceTest(
    @Autowired private val bookings: BookingRepository,
    @Autowired private val students: StudentRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2005, 5, 10)

    private fun closeAt(time: LocalTime, day: LocalDate = today) =
        CloseAttendance(bookings, clockAt(time, day)).close()

    private fun clockAt(time: LocalTime, day: LocalDate = today): Clock =
        Clock.fixed(LocalDateTime.of(day, time).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)

    private fun booking(date: LocalDate, type: String = "FIXED", status: String = "SCHEDULED"): Long {
        val slot = fixtures.slot()
        val reason = if (status == "CANCELLED") "STUDENT" else null
        return fixtures.booking(fixtures.monthlyStudent(slot), slot, type = type, status = status, cancellationReason = reason, date = date)
    }

    private fun statuses(vararg ids: Long) =
        ids.map { jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, it) }

    @Test
    fun `CP13_fixedBookingWithoutAttendanceIsUnrecorded_runTwice`() {
        val scheduledToday = booking(today)
        val scheduledBefore = booking(today.minusDays(3))
        val present = booking(today, status = "PRESENT")
        val absent = booking(today, status = "ABSENT_RECOVERABLE")
        val cancelled = booking(today, status = "CANCELLED")
        val tomorrow = booking(today.plusDays(1))
        val all = longArrayOf(scheduledToday, scheduledBefore, present, absent, cancelled, tomorrow)

        val first = closeAt(LocalTime.of(23, 59))

        assertThat(first.affected).isEqualTo(2)
        assertThat(statuses(*all)).containsExactly(
            "UNRECORDED", "UNRECORDED", "PRESENT", "ABSENT_RECOVERABLE", "CANCELLED", "SCHEDULED",
        )
        val second = closeAt(LocalTime.of(23, 59))
        assertThat(second.affected).isZero()
        assertThat(statuses(*all)).containsExactly(
            "UNRECORDED", "UNRECORDED", "PRESENT", "ABSENT_RECOVERABLE", "CANCELLED", "SCHEDULED",
        )
    }

    @Test
    fun `CP13_closeTwiceMakesTheMakeupUnrecordedAndTheOriginalNotRecoverable`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2005, 4, 12))
        val otherAbsence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2005, 4, 19))
        val makeup = fixtures.booking(student, slot, type = "MAKEUP", originalBookingId = absence, date = today)

        val first = closeAt(LocalTime.of(23, 59))

        assertThat(first.affected).isEqualTo(3)
        assertThat(statuses(makeup, absence, otherAbsence)).containsExactly("UNRECORDED", "NOT_RECOVERABLE", "NOT_RECOVERABLE")
        val second = closeAt(LocalTime.of(23, 59))
        assertThat(second.affected).isZero()
        assertThat(statuses(makeup, absence, otherAbsence)).containsExactly("UNRECORDED", "NOT_RECOVERABLE", "NOT_RECOVERABLE")
    }

    @Test
    fun `RF63_unrecordedExceptionalIsConsumedWithoutTouchingTheMonth`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val closed = fixtures.booking(
            student, slot, status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = LocalDate.of(2005, 4, 12),
        )
        val sameMonthAbsence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2005, 4, 19))
        val makeup = fixtures.booking(student, slot, type = "MAKEUP", originalBookingId = closed, date = today)

        val first = closeAt(LocalTime.of(23, 59))
        val second = closeAt(LocalTime.of(23, 59))

        assertThat(first.affected).isEqualTo(1)
        assertThat(second.affected).isZero()
        assertThat(statuses(makeup, closed, sameMonthAbsence)).containsExactly("UNRECORDED", "CANCELLED", "ABSENT_RECOVERABLE")
    }

    @Test
    fun `CP13_dropInWithoutAttendanceIsUnrecorded`() {
        val dropIn = booking(today, type = "DROP_IN")

        val result = closeAt(LocalTime.of(23, 59))

        assertThat(result.affected).isEqualTo(1)
        assertThat(statuses(dropIn)).containsExactly("UNRECORDED")
    }

    @Test
    fun `RF59_beforeTwentyThreeFiftyNineTodayIsNotClosed`() {
        val yesterday = booking(today.minusDays(1))
        val scheduledToday = booking(today)

        val result = closeAt(LocalTime.of(23, 58))

        assertThat(result.affected).isEqualTo(1)
        assertThat(statuses(yesterday, scheduledToday)).containsExactly("UNRECORDED", "SCHEDULED")
    }

    @Test
    fun `DI106_jobDoesNotOverwriteLateMark`() {
        val bookingId = booking(today)
        val teacher = fixtures.user("LEAD_TEACHER")
        val lateClock = clockAt(LocalTime.of(23, 59, 30))
        RecordLateAttendance(students, bookings, lateClock).record(bookingId, AttendanceMark.PRESENT, teacher)

        val result = CloseAttendance(bookings, lateClock).close()

        assertThat(result.affected).isZero()
        assertThat(statuses(bookingId)).containsExactly("PRESENT")
        assertThat(jdbc.queryForObject("SELECT attendance_recorded_by FROM booking WHERE id = ?", Long::class.java, bookingId))
            .isEqualTo(teacher)
    }

    @Test
    fun `RF59_theResultCarriesTheInstantOfTheRun`() {
        val clock = clockAt(LocalTime.of(23, 59))

        val result = CloseAttendance(bookings, clock).close()

        assertThat(result.ranAt).isEqualTo(clock.instant())
    }

    @Test
    fun `DI201 a nightly close delayed to 00_30 the next day closes the previous day and leaves today scheduled`() {
        val lessonDay = booking(today)
        val dayBefore = booking(today.minusDays(1))
        val nextDay = booking(today.plusDays(1))

        val result = closeAt(LocalTime.of(0, 30), day = today.plusDays(1))

        assertThat(result.affected).isEqualTo(2)
        assertThat(statuses(lessonDay, dayBefore, nextDay)).containsExactly("UNRECORDED", "UNRECORDED", "SCHEDULED")
    }

    @Test
    fun `DI201 a 15-minute close during the day closes the previous day when the nightly run was missed`() {
        val lessonDay = booking(today)
        val nextDay = booking(today.plusDays(1))

        val result = closeAt(LocalTime.of(10, 0), day = today.plusDays(1))

        assertThat(result.affected).isEqualTo(1)
        assertThat(statuses(lessonDay, nextDay)).containsExactly("UNRECORDED", "SCHEDULED")
    }
}
