package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.slots.domain.Slot
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime

/**
 * The booking adapter against the test database; each test is rolled back. Lesson dates are in 2001, so
 * the bulk update of [BookingRepository.markUnrecorded] cannot touch rows other tests committed.
 */
@SpringBootTest
@Transactional
class BookingRepositoryJpaTest(
    @Autowired private val bookings: BookingRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2001, 3, 8)
    private val recordedAt = Instant.parse("2001-03-08T21:30:00Z")

    private fun statusOf(id: Long) = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, id)

    private fun booking(date: LocalDate, status: String = "SCHEDULED"): Long {
        val slot = fixtures.slot()
        val reason = if (status == "CANCELLED") "STUDENT" else null
        return fixtures.booking(fixtures.monthlyStudent(slot), slot, status = status, cancellationReason = reason, date = date)
    }

    @Test
    fun `RF49_saveWritesAttendanceRecorder`() {
        val teacher = fixtures.user("LEAD_TEACHER")
        val id = booking(lessonDate)
        val booking = checkNotNull(bookings.lockById(id))

        booking.recordAttendance(
            AttendanceMark.ABSENT, LocalTime.of(18, 0), occupancy = 0, capacity = Slot.CAPACITY,
            recordedBy = teacher, now = LocalDateTime.of(lessonDate, LocalTime.of(18, 30)), recordedAt = recordedAt,
        )
        bookings.save(booking)

        assertThat(statusOf(id)).isEqualTo("ABSENT_RECOVERABLE")
        assertThat(jdbc.queryForObject("SELECT attendance_recorded_by FROM booking WHERE id = ?", Long::class.java, id))
            .isEqualTo(teacher)
        assertThat(
            jdbc.queryForObject("SELECT attendance_recorded_at FROM booking WHERE id = ?", OffsetDateTime::class.java, id)!!.toInstant(),
        ).isEqualTo(recordedAt)
    }

    @Test
    fun `DI49_saveClearsAttendanceRecorder`() {
        val teacher = fixtures.user("LEAD_TEACHER")
        val id = booking(lessonDate, status = "PRESENT")
        jdbc.update("UPDATE booking SET attendance_recorded_by = ?, attendance_recorded_at = now() WHERE id = ?", teacher, id)
        val booking = checkNotNull(bookings.lockById(id))

        booking.undoAttendance(occupancy = 1, capacity = Slot.CAPACITY, now = LocalDateTime.of(lessonDate, LocalTime.of(18, 30)))
        bookings.save(booking)

        assertThat(statusOf(id)).isEqualTo("SCHEDULED")
        assertThat(jdbc.queryForObject("SELECT attendance_recorded_by FROM booking WHERE id = ?", Long::class.java, id)).isNull()
        assertThat(jdbc.queryForObject("SELECT attendance_recorded_at FROM booking WHERE id = ?", Instant::class.java, id)).isNull()
    }

    @Test
    fun `RF59_markUnrecordedOnlyScheduledUpToTheDate`() {
        val scheduledBefore = booking(lessonDate.minusDays(3))
        val scheduledOnTheDate = booking(lessonDate)
        val scheduledAfter = booking(lessonDate.plusDays(1))
        val present = booking(lessonDate, status = "PRESENT")
        val absent = booking(lessonDate, status = "ABSENT_RECOVERABLE")
        val cancelled = booking(lessonDate, status = "CANCELLED")

        val changed = bookings.markUnrecorded(lessonDate)

        assertThat(changed).isEqualTo(2)
        assertThat(listOf(scheduledBefore, scheduledOnTheDate).map(::statusOf)).containsOnly("UNRECORDED")
        assertThat(statusOf(scheduledAfter)).isEqualTo("SCHEDULED")
        assertThat(statusOf(present)).isEqualTo("PRESENT")
        assertThat(statusOf(absent)).isEqualTo("ABSENT_RECOVERABLE")
        assertThat(statusOf(cancelled)).isEqualTo("CANCELLED")
        assertThat(bookings.markUnrecorded(lessonDate)).isZero()
    }
}
