package ar.melocoton.jobs.application

import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.schema.SchemaFixtures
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
 * The expiry of open make-up requests against the test database; each test is rolled back. Everything is in
 * 2005, so rows other tests committed are never due.
 */
@SpringBootTest
@Transactional
class ExpireMakeupRequestsTest(
    @Autowired private val students: StudentRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val runner: TransactionRunner,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDay = LocalDate.of(2005, 5, 10)
    private val lessonStart = LocalDateTime.of(lessonDay, LocalTime.of(18, 0))

    private fun job(at: LocalDateTime) = ExpireMakeupRequests(students, requests, runner, clockAt(at))

    private fun clockAt(at: LocalDateTime): Clock = Clock.fixed(at.atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)

    private class Fixture(val request: Long, val absence: Long)

    private fun pending(): Fixture {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2005, 4, 26))
        return Fixture(fixtures.makeupRequest(student, absence, slot, targetDate = lessonDay), absence)
    }

    private fun counterProposed(expiresAt: LocalDateTime): Fixture {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2005, 4, 26))
        val request = fixtures.makeupRequest(
            student, absence, slot, status = "COUNTER_PROPOSED", targetDate = lessonDay,
            proposedSlotId = slot, proposedDate = lessonDay, expiresAt = expiresAt.atZone(WorkshopTime.ZONE).toOffsetDateTime(),
        )
        return Fixture(request, absence)
    }

    private fun row(request: Long) = jdbc.queryForMap("SELECT status, close_reason, resolved_by FROM makeup_request WHERE id = ?", request)

    private fun assertExpired(fixture: Fixture) {
        val row = row(fixture.request)
        assertThat(row["status"]).isEqualTo("CANCELLED")
        assertThat(row["close_reason"]).isEqualTo("EXPIRED")
        assertThat(row["resolved_by"]).isNull()
        val absence = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, fixture.absence)
        assertThat(absence).isEqualTo("ABSENT_RECOVERABLE")
    }

    private fun assertUntouched(request: Long, status: String) = assertThat(row(request)["status"]).isEqualTo(status)

    @Test
    fun `CP09_counterProposalPastItsTtl_isExpiredByTheJob`() {
        val counter = counterProposed(expiresAt = lessonStart.minusDays(1))

        val result = job(lessonStart.minusHours(23)).expireCounterProposals()

        assertThat(result.affected).isEqualTo(1)
        assertExpired(counter)
    }

    @Test
    fun `CP09_counterProposalPastTheProposedLessonStart_isExpired`() {
        val counter = counterProposed(expiresAt = lessonStart)

        val result = job(lessonStart).expireCounterProposals()

        assertThat(result.affected).isEqualTo(1)
        assertExpired(counter)
    }

    @Test
    fun `CP11_pendingRequestAtTheLessonStart_isExpired`() {
        val pending = pending()

        val result = job(lessonStart).expirePendingRequests()

        assertThat(result.affected).isEqualTo(1)
        assertExpired(pending)
    }

    @Test
    fun `CP11_pendingRequestsOfSeveralStudents_areAllExpired`() {
        val first = pending()
        val second = pending()

        val result = job(lessonStart).expirePendingRequests()

        assertThat(result.affected).isEqualTo(2)
        assertExpired(first)
        assertExpired(second)
    }

    @Test
    fun `RF48_requestNotDueYet_isUntouched`() {
        val pending = pending()
        val counter = counterProposed(expiresAt = lessonStart)
        val beforeStart = lessonStart.minusMinutes(1)

        val pendingResult = job(beforeStart).expirePendingRequests()
        val counterResult = job(beforeStart).expireCounterProposals()

        assertThat(pendingResult.affected).isZero()
        assertThat(counterResult.affected).isZero()
        assertUntouched(pending.request, "PENDING")
        assertUntouched(counter.request, "COUNTER_PROPOSED")
    }

    @Test
    fun `RF48_pendingRequestForTomorrow_isNotACandidate`() {
        val pending = pending()

        val result = job(lessonStart.minusDays(1)).expirePendingRequests()

        assertThat(result.affected).isZero()
        assertUntouched(pending.request, "PENDING")
    }

    @Test
    fun `RF48_expireCounterProposals_doesNotTouchPendingRequests`() {
        val pending = pending()

        val result = job(lessonStart.plusHours(1)).expireCounterProposals()

        assertThat(result.affected).isZero()
        assertUntouched(pending.request, "PENDING")
    }

    @Test
    fun `RF48_expirePendingRequests_doesNotTouchCounterProposals`() {
        val counter = counterProposed(expiresAt = lessonStart)

        val result = job(lessonStart.plusHours(1)).expirePendingRequests()

        assertThat(result.affected).isZero()
        assertUntouched(counter.request, "COUNTER_PROPOSED")
    }

    @Test
    fun `RN21_expireCounterProposals_twice_secondRunAffectsNothing`() {
        val counter = counterProposed(expiresAt = lessonStart)

        val first = job(lessonStart).expireCounterProposals()
        val second = job(lessonStart).expireCounterProposals()

        assertThat(first.affected).isEqualTo(1)
        assertThat(second.affected).isZero()
        assertExpired(counter)
    }

    @Test
    fun `RN21_expirePendingRequests_twice_secondRunAffectsNothing`() {
        val pending = pending()

        val first = job(lessonStart).expirePendingRequests()
        val second = job(lessonStart).expirePendingRequests()

        assertThat(first.affected).isEqualTo(1)
        assertThat(second.affected).isZero()
        assertExpired(pending)
    }
}
