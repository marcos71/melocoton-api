package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.PendingItemsQueries
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.Role
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestQueries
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
    @Autowired private val students: StudentRepository,
    @Autowired private val makeupQueries: MakeupRequestQueries,
    @Autowired private val withdrawalQueries: WithdrawalRequestQueries,
    @Autowired private val payments: PaymentQueries,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2009, 6, 15)

    private fun useCaseClockAt(time: String): Clock {
        val instant = LocalDateTime.parse("${today}T$time").atZone(WorkshopTime.ZONE).toInstant()
        return Clock.fixed(instant, ZoneOffset.UTC)
    }

    private fun useCaseAt(time: String) = ListPendingItems(queries, makeupQueries, withdrawalQueries, payments, settings, useCaseClockAt(time))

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

    private fun bookingIds(time: String) = useCaseAt(time).list(Role.LEAD_TEACHER).unrecordedBookings.map { it.bookingId }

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
        val before = useCaseAt("12:00").list(Role.LEAD_TEACHER)
        assertThat(before.unrecordedBookings.map { it.bookingId }).containsExactly(marked, other)
        assertThat(before.total).isEqualTo(2)

        RecordLateAttendance(students, bookings, useCaseClockAt("12:00")).record(marked, AttendanceMark.PRESENT, fixtures.user("LEAD_TEACHER"))

        val after = useCaseAt("12:00").list(Role.LEAD_TEACHER)
        assertThat(after.unrecordedBookings.map { it.bookingId }).containsExactly(other)
        assertThat(after.total).isEqualTo(1)
    }

    @Test
    fun `DI94_totalMatchesCount`() {
        val slotId = slot()
        book(slotId, today.minusDays(1), "UNRECORDED")
        book(slotId, today.minusDays(3), "SCHEDULED")

        val items = useCaseAt("12:00").list(Role.LEAD_TEACHER)

        assertThat(items.total).isEqualTo(2)
        assertThat(items.unrecordedBookings).hasSize(2)
    }

    private fun pendingRequest(targetSlot: Long, targetDate: LocalDate, status: String = "PENDING", expiresAt: java.time.OffsetDateTime? = null): Long {
        val student = fixtures.monthlyStudent(targetSlot)
        val absence = fixtures.booking(student, targetSlot, status = "ABSENT_RECOVERABLE", date = today.minusDays(20))
        return fixtures.makeupRequest(
            student, absence, targetSlot, status = status, targetDate = targetDate,
            proposedSlotId = if (status == "COUNTER_PROPOSED") targetSlot else null,
            proposedDate = if (status == "COUNTER_PROPOSED") targetDate else null,
            expiresAt = expiresAt,
        )
    }

    @Test
    fun `DI140_pendingItemsListMakeupRequestsSoonestFirst`() {
        val slotId = slot()
        val later = pendingRequest(slotId, today.plusDays(14))
        val sooner = pendingRequest(slotId, today.plusDays(7))
        val started = pendingRequest(slotId, today.minusDays(1))
        val counterProposed = pendingRequest(
            slotId, today.plusDays(3), status = "COUNTER_PROPOSED",
            expiresAt = today.plusDays(2).atStartOfDay(WorkshopTime.ZONE).toOffsetDateTime(),
        )

        val ids = useCaseAt("12:00").list(Role.LEAD_TEACHER).makeupRequests.map { it.request.request.id }

        assertThat(ids.filter { it in setOf(later, sooner, started, counterProposed) }).containsExactly(sooner, later)
    }

    @Test
    fun `DI154_assistantTeacherSeesNoMakeupRequests`() {
        pendingRequest(slot(), today.plusDays(7))

        val items = useCaseAt("12:00").list(Role.ASSISTANT_TEACHER)

        assertThat(items.makeupRequests).isEmpty()
    }
}
