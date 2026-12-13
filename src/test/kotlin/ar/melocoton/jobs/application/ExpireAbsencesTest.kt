package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.effectiveAbsenceStatus
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.application.port.TransactionRunner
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
 * The persistence of expired absences against the test database; each test is rolled back. Everything is in 2005, so
 * rows other tests committed are never touched.
 */
@SpringBootTest
@Transactional
class ExpireAbsencesTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val runner: TransactionRunner,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2005, 12, 1)
    private val now = LocalDateTime.of(today, LocalTime.NOON)
    private val oldAbsenceDate = LocalDate.of(2005, 1, 10)

    private fun job(at: LocalDateTime = now) = ExpireAbsences(
        students, bookings, requests, settings, runner,
        Clock.fixed(at.atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE),
    )

    private class Student(val id: Long, val slot: Long)

    private fun student(): Student {
        val slot = fixtures.slot()
        return Student(fixtures.monthlyStudent(slot), slot)
    }

    private fun absence(student: Student, date: LocalDate = oldAbsenceDate) =
        fixtures.booking(student.id, student.slot, status = "ABSENT_RECOVERABLE", date = date)

    private fun statusOf(booking: Long) = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, booking)

    @Test
    fun `RF60_expiredAbsence_isPersistedNotRecoverable`() {
        val student = student()
        val expired = absence(student)
        val recent = absence(student, today.minusDays(7))

        val result = job().expire()

        assertThat(result.affected).isEqualTo(1)
        assertThat(statusOf(expired)).isEqualTo("NOT_RECOVERABLE")
        assertThat(statusOf(recent)).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `RF63_expireAbsencesLeavesExceptionalOriginalsCancelled`() {
        val student = student()
        val closed = fixtures.booking(
            student.id, student.slot, status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = oldAbsenceDate,
        )
        val expired = absence(student, oldAbsenceDate.plusDays(7))

        val result = job().expire()

        assertThat(result.affected).isEqualTo(1)
        assertThat(statusOf(closed)).isEqualTo("CANCELLED")
        assertThat(statusOf(expired)).isEqualTo("NOT_RECOVERABLE")
    }

    @Test
    fun `RF60_absenceWithOpenRequest_staysRecoverable`() {
        val student = student()
        val protected = absence(student)
        fixtures.makeupRequest(student.id, protected, student.slot, targetDate = today.plusDays(20))

        val result = job().expire()

        assertThat(result.affected).isZero()
        assertThat(statusOf(protected)).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `D39_absenceWhoseRequestIsDue_isExpired`() {
        val student = student()
        val absence = absence(student)
        val dueRequest = fixtures.makeupRequest(student.id, absence, student.slot, targetDate = LocalDate.of(2005, 2, 1))

        val result = job().expire()

        assertThat(result.affected).isEqualTo(1)
        assertThat(statusOf(absence)).isEqualTo("NOT_RECOVERABLE")
        val requestStatus = jdbc.queryForObject("SELECT status FROM makeup_request WHERE id = ?", String::class.java, dueRequest)
        assertThat(requestStatus).isEqualTo("PENDING")
    }

    @Test
    fun `RF60_persistedStatusEqualsEffectiveStatusBeforeTheRun`() {
        val student = student()
        val ids = listOf(absence(student), absence(student, LocalDate.of(2005, 8, 20)), absence(student, today.minusDays(3)))
        val maxAge = settings.get().absenceMaxAgeMonths
        val makeups = bookings.findMakeupRecords(student.id)
        val effectiveBefore = bookings.findRecoverableAbsences(student.id).associate {
            it.id to effectiveAbsenceStatus(it.id, it.status, it.lessonDate, makeups, false, maxAge, now).name
        }

        job().expire()

        assertThat(ids.map(::statusOf)).containsExactlyElementsOf(ids.map { effectiveBefore.getValue(it) })
    }

    @Test
    fun `RN21_expireAbsences_twice_secondRunAffectsNothing`() {
        val student = student()
        val expired = absence(student)

        val first = job().expire()
        val second = job().expire()

        assertThat(first.affected).isEqualTo(1)
        assertThat(second.affected).isZero()
        assertThat(statusOf(expired)).isEqualTo("NOT_RECOVERABLE")
    }

    @Test
    fun `DI201 expire-absences delayed to 00_30 settles the absences whose window closed the previous day and keeps the rest`() {
        val student = student()
        val lastDayOfWindow = LocalDate.of(2005, 9, 15)
        val maxAge = settings.get().absenceMaxAgeMonths.toLong()
        val windowClosedYesterday = absence(student, lastDayOfWindow.minusMonths(maxAge))
        val windowClosesToday = absence(student, lastDayOfWindow.minusMonths(maxAge).plusDays(1))
        val atMidnightAfter = LocalDateTime.of(lastDayOfWindow.plusDays(1), LocalTime.of(0, 30))

        val result = job(atMidnightAfter).expire()

        assertThat(result.affected).isEqualTo(1)
        assertThat(statusOf(windowClosedYesterday)).isEqualTo("NOT_RECOVERABLE")
        assertThat(statusOf(windowClosesToday)).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `DI201 the persisted result at 00_30 equals the effective state read at the same instant`() {
        val student = student()
        val lastDayOfWindow = LocalDate.of(2005, 9, 15)
        val maxAge = settings.get().absenceMaxAgeMonths
        val lessonDates = listOf(-1L, 0L, 1L).map { lastDayOfWindow.minusMonths(maxAge.toLong()).plusDays(it) }
        val ids = lessonDates.map { absence(student, it) }
        val at = LocalDateTime.of(lastDayOfWindow.plusDays(1), LocalTime.of(0, 30))
        val makeups = bookings.findMakeupRecords(student.id)
        val effectiveBefore = bookings.findRecoverableAbsences(student.id).associate {
            it.id to effectiveAbsenceStatus(it.id, it.status, it.lessonDate, makeups, false, maxAge, at).name
        }

        job(at).expire()

        assertThat(ids.map(::statusOf)).containsExactlyElementsOf(ids.map { effectiveBefore.getValue(it) })
    }
}
