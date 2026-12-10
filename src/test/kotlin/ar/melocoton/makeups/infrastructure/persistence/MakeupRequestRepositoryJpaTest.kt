package ar.melocoton.makeups.infrastructure.persistence

import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.WorkshopTime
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

/**
 * The coarse pre-filters of the expiry jobs against the test database; each test is rolled back. Dates are in 2005,
 * so rows other tests committed are never in the way.
 */
@SpringBootTest
@Transactional
class MakeupRequestRepositoryJpaTest(
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2005, 5, 10)
    private val expiry = LocalDateTime.of(today, LocalTime.of(18, 0)).atZone(WorkshopTime.ZONE)

    private fun student(
        status: String = "PENDING",
        targetDate: LocalDate = today,
        expiresAt: Instant? = null,
    ): Long {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2005, 4, 26))
        val counterProposed = status == "COUNTER_PROPOSED"
        fixtures.makeupRequest(
            student, absence, slot, status = status, targetDate = targetDate,
            makeupBookingId = absence.takeIf { status == "APPROVED" }, // any booking satisfies the approved-needs-a-booking check
            proposedSlotId = slot.takeIf { counterProposed }, proposedDate = targetDate.takeIf { counterProposed },
            expiresAt = expiresAt?.atZone(WorkshopTime.ZONE)?.toOffsetDateTime(),
        )
        return student
    }

    @Test
    fun `RF48_pendingPreFilter_includesTargetDateEqualToToday_excludesLaterDates`() {
        val earlier = student(targetDate = today.minusDays(1))
        val sameDay = student(targetDate = today)
        val later = student(targetDate = today.plusDays(1))

        val found = requests.findStudentIdsWithPendingRequestUpTo(today)

        assertThat(found).contains(earlier, sameDay).doesNotContain(later)
    }

    @Test
    fun `RF48_counterProposalPreFilter_includesExpiryExactlyAtNow_excludesLaterExpiry`() {
        val earlier = student("COUNTER_PROPOSED", expiresAt = expiry.toInstant().minusSeconds(60))
        val atNow = student("COUNTER_PROPOSED", expiresAt = expiry.toInstant())
        val later = student("COUNTER_PROPOSED", expiresAt = expiry.toInstant().plusSeconds(1))

        val found = requests.findStudentIdsWithCounterProposalExpiredBy(expiry.toInstant())

        assertThat(found).contains(earlier, atNow).doesNotContain(later)
    }

    @Test
    fun `RF48_preFilters_ignoreOtherStatuses`() {
        val pending = student("PENDING")
        val counter = student("COUNTER_PROPOSED", expiresAt = expiry.toInstant())
        val approved = student("APPROVED", expiresAt = expiry.toInstant())
        val cancelled = student("CANCELLED", expiresAt = expiry.toInstant())

        val pendingFound = requests.findStudentIdsWithPendingRequestUpTo(today)
        val counterFound = requests.findStudentIdsWithCounterProposalExpiredBy(expiry.toInstant())

        assertThat(pendingFound).contains(pending).doesNotContain(counter, approved, cancelled)
        assertThat(counterFound).contains(counter).doesNotContain(pending, approved, cancelled)
    }
}
