package ar.melocoton.makeups.infrastructure.persistence

import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequest
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.makeups.domain.OpenRequestExists
import ar.melocoton.schema.SchemaFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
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

/** The make-up request adapters against the test database; each test is rolled back. Dates are in 2001. */
@SpringBootTest
@Transactional
class MakeupRequestPersistenceTest(
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val queries: MakeupRequestQueries,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val createdAt = Instant.parse("2001-03-01T12:00:00Z")
    private val slot = fixtures.slot()

    private var absenceDay = 0L

    /** A new absence of the student, on a different day each time (one active booking per lesson). */
    private fun absenceOf(student: Long) =
        fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2001, 1, 1).plusDays(absenceDay++))

    private fun create(student: Long, targetDate: LocalDate, targetSlot: Long = slot): MakeupRequest =
        requests.create(student, absenceOf(student), targetSlot, targetDate, createdBy = student, createdAt = createdAt)

    @Test
    fun `RN07_secondOpenRequestMapsToOpenRequestExists`() {
        val student = fixtures.monthlyStudent(slot)
        create(student, LocalDate.of(2001, 3, 12))

        assertThatThrownBy { create(student, LocalDate.of(2001, 3, 19)) }.isInstanceOf(OpenRequestExists::class.java)
    }

    @Test
    fun `DI140_pendingRequestsSoonestLessonFirst`() {
        val laterId = create(fixtures.monthlyStudent(slot), LocalDate.of(2001, 3, 26)).id
        val soonestId = create(fixtures.monthlyStudent(slot), LocalDate.of(2001, 3, 5)).id
        val sameDayFirstId = create(fixtures.monthlyStudent(slot), LocalDate.of(2001, 3, 12)).id
        val sameDaySecondId = create(fixtures.monthlyStudent(slot), LocalDate.of(2001, 3, 12)).id
        val counterProposedStudent = fixtures.monthlyStudent(slot)
        val counterProposed = fixtures.makeupRequest(
            counterProposedStudent, absenceOf(counterProposedStudent), slot, status = "COUNTER_PROPOSED",
            targetDate = LocalDate.of(2001, 3, 1), proposedSlotId = slot, proposedDate = LocalDate.of(2001, 3, 8),
            expiresAt = OffsetDateTime.parse("2001-03-06T12:00:00Z"),
        )

        val ours = setOf(laterId, soonestId, sameDayFirstId, sameDaySecondId, counterProposed)
        val pendingIds = queries.findPending().map { it.request.id }.filter { it in ours }

        assertThat(pendingIds).containsExactly(soonestId, sameDayFirstId, sameDaySecondId, laterId)
    }

    @Test
    fun `DI148_studentRequestsNewestFirstAndDetailCarriesTheScreenData`() {
        val student = fixtures.monthlyStudent(slot)
        val older = fixtures.makeupRequest(
            student, absenceOf(student), slot, status = "REJECTED", createdAt = OffsetDateTime.parse("2001-02-01T12:00:00Z"),
        )
        val newer = create(student, LocalDate.of(2001, 3, 12)).id

        assertThat(queries.findByStudent(student).map { it.request.id }).containsExactly(newer, older)
        val detail = checkNotNull(queries.findDetail(newer))
        assertThat(detail.studentName).isEqualTo("Test")
        assertThat(detail.originalLessonDate).isEqualTo(LocalDate.of(2001, 1, 2))
        assertThat(detail.originalStartTime).isEqualTo(LocalTime.of(18, 0))
        assertThat(detail.targetEndTime).isEqualTo(LocalTime.of(20, 0))
        assertThat(detail.proposedEndTime).isNull()
        assertThat(detail.request.targetStartsAt).isEqualTo(LocalDateTime.of(2001, 3, 12, 18, 0))
        assertThat(queries.findDetail(-1)).isNull()
    }

    @Test
    fun `RN07_findOpenByStudentIgnoresClosedRequests`() {
        val onlyClosed = fixtures.monthlyStudent(slot)
        fixtures.makeupRequest(onlyClosed, absenceOf(onlyClosed), slot, status = "REJECTED")
        fixtures.makeupRequest(onlyClosed, absenceOf(onlyClosed), slot, status = "CANCELLED")
        val withOpen = fixtures.monthlyStudent(slot)
        fixtures.makeupRequest(withOpen, absenceOf(withOpen), slot, status = "REJECTED")
        val open = create(withOpen, LocalDate.of(2001, 3, 12)).id

        assertThat(queries.findOpenByStudent(onlyClosed)).isNull()
        assertThat(queries.findOpenByStudent(withOpen)?.request?.id).isEqualTo(open)
    }

    @Test
    fun `RN19_counterProposalRoundTripKeepsTheDeadlineInUtc`() {
        val student = fixtures.monthlyStudent(slot)
        val request = create(student, LocalDate.of(2001, 3, 12))
        val now = LocalDateTime.of(2001, 3, 10, 10, 0)

        val locked = checkNotNull(requests.lockById(request.id))
        locked.counterPropose(
            slotId = slot, date = LocalDate.of(2001, 3, 20), startsAt = LocalDateTime.of(2001, 3, 20, 18, 0),
            ttlHours = 48, by = student, at = createdAt, now = now,
        )
        requests.save(locked)

        val deadlineInWorkshopTime = LocalDateTime.of(2001, 3, 12, 10, 0)
        val stored = jdbc.queryForObject("SELECT expires_at FROM makeup_request WHERE id = ?", OffsetDateTime::class.java, request.id)!!
        assertThat(stored.toInstant()).isEqualTo(Instant.parse("2001-03-12T13:00:00Z"))
        val reloaded = checkNotNull(requests.findById(request.id))
        assertThat(reloaded.status).isEqualTo(MakeupRequestStatus.COUNTER_PROPOSED)
        assertThat(reloaded.expiresAt).isEqualTo(deadlineInWorkshopTime)
        assertThat(reloaded.proposedStartsAt).isEqualTo(LocalDateTime.of(2001, 3, 20, 18, 0))
        assertThat(requests.lockOpenByStudent(student)?.id).isEqualTo(request.id)
    }

    @Test
    fun `DI151_aSavedExpiryIsSeenByAJdbcReadInTheSameTransaction`() {
        val student = fixtures.monthlyStudent(slot)
        val created = create(student, LocalDate.of(2001, 3, 12))
        val locked = checkNotNull(requests.lockOpenByStudent(student))
        assertThat(locked.id).isEqualTo(created.id)

        val due = LocalDateTime.of(2001, 3, 12, 18, 0)
        assertThat(locked.expireIfDue(due, Instant.parse("2001-03-12T21:00:00Z"))).isTrue()
        requests.save(locked)

        assertThat(queries.findDetail(created.id)?.request?.status).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(requests.lockOpenByStudent(student)).isNull()
    }

    @Test
    fun `RF18_approvedRequestIsFoundByItsMakeupBooking`() {
        val student = fixtures.monthlyStudent(slot)
        val absence = absenceOf(student)
        val makeup = fixtures.booking(
            student, slot, type = "MAKEUP", originalBookingId = absence, date = LocalDate.of(2001, 3, 12),
        )
        val id = fixtures.makeupRequest(
            student, absence, slot, status = "APPROVED", makeupBookingId = makeup, targetDate = LocalDate.of(2001, 3, 12),
        )

        assertThat(requests.lockByMakeupBookingId(makeup)?.id).isEqualTo(id)
        assertThat(requests.lockByMakeupBookingId(-1)).isNull()
        assertThat(requests.lockOpenByStudent(student)).isNull()
    }

    @Test
    fun `RF06_findOpenStudentIdsTargetingUsesTheProposalWhenCounterProposed`() {
        val otherSlot = fixtures.slot()
        val pendingStudent = fixtures.monthlyStudent(slot)
        create(pendingStudent, LocalDate.of(2001, 3, 12), targetSlot = otherSlot)
        val proposedStudent = fixtures.monthlyStudent(slot)
        fixtures.makeupRequest(
            proposedStudent, absenceOf(proposedStudent), slot, status = "COUNTER_PROPOSED", targetDate = LocalDate.of(2001, 3, 12),
            proposedSlotId = otherSlot, proposedDate = LocalDate.of(2001, 3, 19), expiresAt = OffsetDateTime.parse("2001-03-06T12:00:00Z"),
        )
        val elsewhereStudent = fixtures.monthlyStudent(slot)
        create(elsewhereStudent, LocalDate.of(2001, 3, 12))

        assertThat(requests.findOpenStudentIdsTargeting(otherSlot)).containsExactlyInAnyOrder(pendingStudent, proposedStudent)
        assertThat(requests.findOpenStudentIdsTargeting(slot)).containsExactly(elsewhereStudent)
        assertThat(requests.findOpenByStudent(proposedStudent)?.status).isEqualTo(MakeupRequestStatus.COUNTER_PROPOSED)
    }
}
