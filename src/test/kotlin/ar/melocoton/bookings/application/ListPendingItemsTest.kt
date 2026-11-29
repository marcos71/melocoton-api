package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.PendingItemsQueries
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.WorkshopTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * The Pendientes read against the test database with explicit clocks; each test is rolled back. Other tests
 * may leave committed bookings behind, so these use dates around 2009, which no other test uses.
 */
@SpringBootTest
@Transactional
class ListPendingItemsTest(
    @Autowired private val queries: PendingItemsQueries,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2009, 6, 15)

    private fun useCaseClockAt(time: String): Clock {
        val instant = LocalDateTime.parse("${today}T$time").atZone(WorkshopTime.ZONE).toInstant()
        return Clock.fixed(instant, ZoneOffset.UTC)
    }

    private fun useCaseAt(time: String) = ListPendingItems(queries, useCaseClockAt(time))

    private fun slot(start: String = "18:00", end: String = "20:00"): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (2, ?::time, ?::time) RETURNING id",
        Long::class.java, start, end,
    )!!

    private fun book(slotId: Long, date: LocalDate, status: String, name: String = "Student"): Long {
        val studentId = fixtures.monthlyStudent(slotId)
        jdbc.update("UPDATE app_user SET name = ? WHERE id = ?", name, studentId)
        return fixtures.booking(
            studentId, slotId, status = status, date = date,
            cancellationReason = if (status == "CANCELLED") "STUDENT" else null,
        )
    }

    private fun bookingIds(time: String) = useCaseAt(time).list().unrecordedBookings.map { it.bookingId }

    @Test
    fun `DI95_unrecordedOfTheLastThirtyDaysNewestFirst`() {
        val late = slot(start = "19:00", end = "21:00")
        val early = slot(start = "10:00", end = "12:00")
        val yesterday = book(early, today.minusDays(1), "UNRECORDED")
        val sameDayLate = book(late, today.minusDays(2), "UNRECORDED")
        val sameDayEarly = book(early, today.minusDays(2), "UNRECORDED")
        val oldestIncluded = book(early, today.minusDays(30), "UNRECORDED")
        book(early, today.minusDays(31), "UNRECORDED")

        assertThat(bookingIds("12:00")).containsExactly(yesterday, sameDayLate, sameDayEarly, oldestIncluded)
    }

    @Test
    fun `RN21_scheduledPastBookingCountsWithoutTheJob`() {
        val slotId = slot()
        val past = book(slotId, today.minusDays(1), "SCHEDULED")

        assertThat(bookingIds("12:00")).containsExactly(past)
    }

    @Test
    fun `DI94_otherStatusesAreNotPending`() {
        val slotId = slot()
        book(slotId, today.minusDays(1), "PRESENT")
        book(slotId, today.minusDays(1), "ABSENT")
        book(slotId, today.minusDays(1), "ABSENT_RECOVERABLE")
        book(slotId, today.minusDays(1), "CANCELLED")
        book(slotId, today, "SCHEDULED")

        assertThat(bookingIds("23:58")).isEmpty()
    }

    @Test
    fun `RN21_todayCountsOnlyFromTwentyThreeFiftyNine`() {
        val slotId = slot()
        val todays = book(slotId, today, "SCHEDULED")

        assertThat(bookingIds("23:58")).isEmpty()
        assertThat(bookingIds("23:59")).containsExactly(todays)
    }

    @Test
    fun `DI106_leavesPendingItems`() {
        val slotId = slot()
        val marked = book(slotId, today.minusDays(1), "UNRECORDED")
        val other = book(slotId, today.minusDays(2), "UNRECORDED")
        val before = useCaseAt("12:00").list()
        assertThat(before.unrecordedBookings.map { it.bookingId }).containsExactly(marked, other)
        assertThat(before.total).isEqualTo(2)

        RecordLateAttendance(bookings, useCaseClockAt("12:00")).record(marked, AttendanceMark.PRESENT, fixtures.user("LEAD_TEACHER"))

        val after = useCaseAt("12:00").list()
        assertThat(after.unrecordedBookings.map { it.bookingId }).containsExactly(other)
        assertThat(after.total).isEqualTo(1)
    }

    @Test
    fun `DI94_totalMatchesCount`() {
        val slotId = slot()
        book(slotId, today.minusDays(1), "UNRECORDED")
        book(slotId, today.minusDays(3), "SCHEDULED")

        val items = useCaseAt("12:00").list()

        assertThat(items.total).isEqualTo(2)
        assertThat(items.unrecordedBookings).hasSize(2)
    }
}
