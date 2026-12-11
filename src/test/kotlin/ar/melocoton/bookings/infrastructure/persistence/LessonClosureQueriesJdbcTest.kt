package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.LessonClosureQueries
import ar.melocoton.schema.SchemaFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

/** The closure preview read against the test database; each test is rolled back. Dates are in 2003. */
@SpringBootTest
@Transactional
class LessonClosureQueriesJdbcTest(
    @Autowired private val queries: LessonClosureQueries,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lesson = LocalDate.of(2003, 3, 4)
    private val otherWeek = LocalDate.of(2003, 3, 11)
    private val before = Instant.parse("2003-03-03T00:00:00Z")

    @Test
    fun `CU19_2_impactCountsEachKindAndListsDropIns`() {
        val slot = fixtures.slot()
        val otherSlot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        fixtures.booking(student, slot, date = lesson)
        fixtures.booking(fixtures.monthlyStudent(slot), slot, date = lesson)
        fixtures.booking(fixtures.monthlyStudent(slot), slot, date = lesson, status = "CANCELLED", cancellationReason = "STUDENT")
        fixtures.booking(fixtures.monthlyStudent(slot), slot, date = otherWeek)
        val makeupStudent = fixtures.monthlyStudent(otherSlot)
        val absence = fixtures.booking(makeupStudent, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2003, 2, 4))
        fixtures.booking(makeupStudent, slot, type = "MAKEUP", originalBookingId = absence, date = lesson)
        val zoe = fixtures.dropInStudent().also { jdbc.update("UPDATE app_user SET name = 'Zoe' WHERE id = ?", it) }
        val ana = fixtures.dropInStudent().also { jdbc.update("UPDATE app_user SET name = 'Ana' WHERE id = ?", it) }
        listOf(zoe, ana).forEach { fixtures.booking(it, slot, type = "DROP_IN", date = lesson) }
        fixtures.booking(fixtures.dropInStudent(), slot, type = "DROP_IN", date = otherWeek)
        val pending = fixtures.monthlyStudent(otherSlot)
        fixtures.makeupRequest(pending, fixtures.booking(pending, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2003, 2, 4)), slot, targetDate = lesson)
        val counter = fixtures.monthlyStudent(otherSlot)
        fixtures.makeupRequest(
            counter, fixtures.booking(counter, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2003, 2, 4)), otherSlot,
            status = "COUNTER_PROPOSED", targetDate = otherWeek, proposedSlotId = slot, proposedDate = lesson,
            expiresAt = OffsetDateTime.parse("2003-03-03T12:00:00Z"),
        )
        val elsewhere = fixtures.monthlyStudent(otherSlot)
        fixtures.makeupRequest(elsewhere, fixtures.booking(elsewhere, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2003, 2, 4)), slot, targetDate = otherWeek)

        val impact = queries.findImpact(slot, lesson, before)

        assertThat(impact.fixedBookings).isEqualTo(2)
        assertThat(impact.makeupBookings).isEqualTo(1)
        assertThat(impact.openRequests).isEqualTo(2)
        assertThat(impact.dropIns.map { it.studentId }).containsExactly(ana, zoe)
        assertThat(impact.dropIns.first().name).isEqualTo("Ana")
        assertThat(impact.dropIns.first().phone).isEqualTo("1100000000")
    }

    @Test
    fun `CU19_2_aLessonWithoutBookingsHasNoImpact`() {
        val impact = queries.findImpact(fixtures.slot(), lesson, before)

        assertThat(impact.fixedBookings).isZero()
        assertThat(impact.makeupBookings).isZero()
        assertThat(impact.openRequests).isZero()
        assertThat(impact.dropIns).isEmpty()
    }

    @Test
    fun `CU19_4c_findDropInsListsOnlyScheduledDropInsByName`() {
        val slot = fixtures.slot()
        val zoe = fixtures.dropInStudent().also { jdbc.update("UPDATE app_user SET name = 'Zoe' WHERE id = ?", it) }
        val ana = fixtures.dropInStudent().also { jdbc.update("UPDATE app_user SET name = 'Ana' WHERE id = ?", it) }
        listOf(zoe, ana).forEach { fixtures.booking(it, slot, type = "DROP_IN", date = lesson) }
        fixtures.booking(fixtures.dropInStudent(), slot, type = "DROP_IN", date = lesson, status = "CANCELLED", cancellationReason = "STUDENT")
        fixtures.booking(fixtures.dropInStudent(), slot, type = "DROP_IN", date = otherWeek)
        fixtures.booking(fixtures.monthlyStudent(slot), slot, date = lesson)

        val dropIns = queries.findDropIns(slot, lesson)

        assertThat(dropIns.map { it.studentId }).containsExactly(ana, zoe)
        assertThat(dropIns.first().name).isEqualTo("Ana")
    }

    @Test
    fun `RN21_expiredCounterProposalIsNotCountedInTheImpact`() {
        val slot = fixtures.slot()
        val otherSlot = fixtures.slot()
        listOf("2003-03-03T12:00:00Z", "2003-03-03T00:00:00Z").forEach { expiresAt ->
            val student = fixtures.monthlyStudent(otherSlot)
            fixtures.makeupRequest(
                student, fixtures.booking(student, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2003, 2, 4)), otherSlot,
                status = "COUNTER_PROPOSED", targetDate = otherWeek, proposedSlotId = slot, proposedDate = lesson,
                expiresAt = OffsetDateTime.parse(expiresAt),
            )
        }

        val impact = queries.findImpact(slot, lesson, Instant.parse("2003-03-03T06:00:00Z"))

        assertThat(impact.openRequests).isEqualTo(1)
    }
}
