package ar.melocoton.bookings.application

import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.BookingNotFound
import ar.melocoton.schema.SchemaFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** Late attendance against the test database, with the clock fixed at 2026-11-19; each test is rolled back (DI-106). */
@SpringBootTest
@Transactional
@Import(FixedClockTestConfig::class)
class RecordLateAttendanceTest(
    @Autowired private val recordLateAttendance: RecordLateAttendance,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)

    @Test
    fun `DI106_lateMarkPersistsRecorder`() {
        val slotId = fixtures.slot()
        val bookingId = fixtures.booking(
            fixtures.monthlyStudent(slotId), slotId, status = "UNRECORDED", date = FixedClockTestConfig.TODAY.minusDays(10),
        )
        val teacher = fixtures.user("ASSISTANT_TEACHER")

        recordLateAttendance.record(bookingId, AttendanceMark.ABSENT, teacher)

        val (status, by, at) = jdbc.queryForObject(
            "SELECT status, attendance_recorded_by, attendance_recorded_at FROM booking WHERE id = ?",
            { rs, _ -> Triple(rs.getString(1), rs.getLong(2), rs.getTimestamp(3)?.toInstant()) },
            bookingId,
        )!!
        assertThat(status).isEqualTo("ABSENT_RECOVERABLE")
        assertThat(by).isEqualTo(teacher)
        assertThat(at).isEqualTo(FixedClockTestConfig.NOW).isInstanceOf(Instant::class.java)
    }

    @Test
    fun `DI106_unknownBookingIsNotFound`() {
        assertThatThrownBy { recordLateAttendance.record(Long.MAX_VALUE, AttendanceMark.PRESENT, 1) }
            .isInstanceOf(BookingNotFound::class.java)
    }
}
