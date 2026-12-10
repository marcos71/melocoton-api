package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import javax.sql.DataSource

/**
 * One transaction per student in the expiry jobs (RN-21, RF-60, RNF-18), against the real database and committing as
 * in production: a student whose row is locked by someone else times out, the others are still committed and the
 * next run settles the one that failed. Not `@Transactional`, because a test transaction would make every student
 * join it. Everything is in 2010 so no other committed test has rows these jobs would pick up; the API role cannot
 * delete, so each test deactivates its slots and closes its rows at the end.
 */
@SpringBootTest
class ExpireJobsIsolationTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val runner: TransactionRunner,
    @Autowired private val dataSource: DataSource,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDay = LocalDate.of(2010, 5, 10)
    private val lessonStart = LocalDateTime.of(lessonDay, LocalTime.of(18, 0))
    private val absenceDay = LocalDate.of(2010, 4, 26)
    private val laterDay = LocalDate.of(2010, 12, 1)

    private fun clockAt(at: LocalDateTime) = Clock.fixed(at.atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)

    private class Student(val id: Long, val slot: Long)

    private fun student(): Student {
        val slot = fixtures.slot()
        return Student(fixtures.monthlyStudent(slot, startDate = LocalDate.of(2010, 1, 1)), slot)
    }

    /** Creates the first student before the second, so the first has the lower id and the job reaches it first. */
    private fun <T> withTwoStudents(block: (locked: Student, other: Student) -> T): T {
        val locked = student()
        val other = student()
        try {
            return block(locked, other)
        } finally {
            jdbc.update("UPDATE slot SET active = false WHERE id IN (?, ?)", locked.slot, other.slot)
            jdbc.update("UPDATE booking SET status = 'NOT_RECOVERABLE' WHERE student_id IN (?, ?) AND status = 'ABSENT_RECOVERABLE'", locked.id, other.id)
        }
    }

    private fun <T> whileStudentRowIsLocked(student: Student, block: () -> T): T =
        dataSource.connection.use { holder ->
            holder.autoCommit = false
            holder.prepareStatement("SELECT 1 FROM student WHERE user_id = ? FOR UPDATE").use { statement ->
                statement.setLong(1, student.id)
                statement.executeQuery().close()
            }
            try {
                block()
            } finally {
                holder.rollback()
            }
        }

    private fun pendingRequest(student: Student): Long {
        val absence = fixtures.booking(student.id, student.slot, status = "ABSENT_RECOVERABLE", date = absenceDay)
        return fixtures.makeupRequest(student.id, absence, student.slot, targetDate = lessonDay)
    }

    private fun absence(student: Student) = fixtures.booking(student.id, student.slot, status = "ABSENT_RECOVERABLE", date = absenceDay)

    private fun requestStatus(request: Long) = jdbc.queryForObject("SELECT status FROM makeup_request WHERE id = ?", String::class.java, request)

    private fun bookingStatus(booking: Long) = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, booking)

    @Test
    fun `RN21_CP11_lockedStudent_doesNotRollBackTheOthers`() {
        withTwoStudents { locked, other ->
            val lockedRequest = pendingRequest(locked)
            val otherRequest = pendingRequest(other)
            val job = ExpireMakeupRequests(students, requests, runner, clockAt(lessonStart))

            whileStudentRowIsLocked(locked) {
                assertThatThrownBy { job.expirePendingRequests() }.isInstanceOf(DataAccessException::class.java)
            }

            assertThat(requestStatus(otherRequest)).isEqualTo("CANCELLED")
            assertThat(requestStatus(lockedRequest)).isEqualTo("PENDING")
            assertThat(job.expirePendingRequests().affected).isEqualTo(1)
            assertThat(requestStatus(lockedRequest)).isEqualTo("CANCELLED")
        }
    }

    @Test
    fun `RN21_RF60_lockedStudent_doesNotRollBackTheOthers`() {
        withTwoStudents { locked, other ->
            val lockedAbsence = absence(locked)
            val otherAbsence = absence(other)
            val job = ExpireAbsences(students, bookings, requests, settings, runner, clockAt(laterDay.atTime(LocalTime.NOON)))

            whileStudentRowIsLocked(locked) {
                assertThatThrownBy { job.expire() }.isInstanceOf(DataAccessException::class.java)
            }

            assertThat(bookingStatus(otherAbsence)).isEqualTo("NOT_RECOVERABLE")
            assertThat(bookingStatus(lockedAbsence)).isEqualTo("ABSENT_RECOVERABLE")
            assertThat(job.expire().affected).isEqualTo(1)
            assertThat(bookingStatus(lockedAbsence)).isEqualTo("NOT_RECOVERABLE")
        }
    }
}
