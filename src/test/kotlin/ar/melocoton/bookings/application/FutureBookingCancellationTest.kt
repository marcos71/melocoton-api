package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.makeups.domain.RequestCloseReason
import ar.melocoton.schema.SchemaFixtures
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

/** The shared cancellation step against the test database; each test is rolled back. Dates are in 2001. */
@SpringBootTest
@Transactional
class FutureBookingCancellationTest(
    @Autowired private val bookings: BookingRepository,
    @Autowired private val requests: MakeupRequestRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val cancellation = FutureBookingCancellation(bookings, requests)
    private val now = LocalDateTime.of(2001, 3, 1, 9, 0)
    private val at = Instant.parse("2001-03-01T12:00:00Z")
    private val slot = fixtures.slot()
    private val startTimes = mapOf(slot to LocalTime.of(18, 0))
    private val allTypes = BookingType.entries.toSet()

    private fun statusOf(bookingId: Long) = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, bookingId)

    private fun requestRow(requestId: Long) = jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", requestId)

    @Test
    fun `RF22_cancelledMakeupClosesItsRequestAsBookingCancelled`() {
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2001, 2, 5))
        val makeup = fixtures.booking(student, slot, type = "MAKEUP", originalBookingId = absence, date = LocalDate.of(2001, 3, 12))
        val request = fixtures.makeupRequest(student, absence, slot, status = "APPROVED", targetDate = LocalDate.of(2001, 3, 12), makeupBookingId = makeup)
        val fixed = fixtures.booking(student, slot, date = LocalDate.of(2001, 3, 19))
        val started = fixtures.booking(student, slot, date = LocalDate.of(2001, 3, 1))
        val locked = bookings.lockScheduledByStudent(student, LocalDate.of(2001, 3, 1), allTypes)

        // 19:00: today's lesson, which starts at 18:00, has already started.
        val result = cancellation.cancel(locked, startTimes, CancellationReason.WITHDRAWAL, now.withHour(19), at)

        assertThat(result).isEqualTo(CancelledBookings(fixed = 1, dropIn = 0, makeup = 1))
        assertThat(statusOf(makeup)).isEqualTo("CANCELLED")
        assertThat(statusOf(fixed)).isEqualTo("CANCELLED")
        assertThat(statusOf(started)).isEqualTo("SCHEDULED")
        assertThat(jdbc.queryForObject("SELECT late_cancellation FROM booking WHERE id = ?", Boolean::class.java, makeup)).isFalse()
        assertThat(requestRow(request)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "BOOKING_CANCELLED")
        assertThat(statusOf(absence)).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `RF22_closeOpenRequestClosesThePendingRequestWithTheReason`() {
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2001, 2, 5))
        val request = fixtures.makeupRequest(student, absence, slot, targetDate = LocalDate.of(2001, 3, 12))

        assertThat(cancellation.closeOpenRequest(student, RequestCloseReason.WITHDRAWAL, now, at)).isTrue()

        assertThat(requestRow(request)).containsEntry("status", MakeupRequestStatus.CANCELLED.name).containsEntry("close_reason", "WITHDRAWAL")
        assertThat(cancellation.closeOpenRequest(student, RequestCloseReason.WITHDRAWAL, now, at)).isFalse()
    }

    @Test
    fun `RF06_closeOpenRequestOnlyTargetingLeavesRequestsOfOtherSlots`() {
        val otherSlot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2001, 2, 5))
        val request = fixtures.makeupRequest(student, absence, slot, targetDate = LocalDate.of(2001, 3, 12))

        assertThat(cancellation.closeOpenRequest(student, RequestCloseReason.SLOT_DEACTIVATED, now, at, onlyTargeting = otherSlot)).isFalse()
        assertThat(requestRow(request)).containsEntry("status", "PENDING")
        assertThat(cancellation.closeOpenRequest(student, RequestCloseReason.SLOT_DEACTIVATED, now, at, onlyTargeting = slot)).isTrue()
        assertThat(requestRow(request)).containsEntry("close_reason", "SLOT_DEACTIVATED")
    }

    @Test
    fun `RF06_aCounterProposalIsClosedByItsProposedSlotNotItsTarget`() {
        val proposedSlot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2001, 2, 5))
        val request = fixtures.makeupRequest(
            student, absence, slot, status = "COUNTER_PROPOSED", targetDate = LocalDate.of(2001, 3, 12),
            proposedSlotId = proposedSlot, proposedDate = LocalDate.of(2001, 3, 19),
            expiresAt = OffsetDateTime.parse("2001-03-10T12:00:00Z"),
        )

        assertThat(cancellation.closeOpenRequest(student, RequestCloseReason.SLOT_DEACTIVATED, now, at, onlyTargeting = slot)).isFalse()
        assertThat(cancellation.closeOpenRequest(student, RequestCloseReason.SLOT_DEACTIVATED, now, at, onlyTargeting = proposedSlot)).isTrue()
        assertThat(requestRow(request)).containsEntry("close_reason", "SLOT_DEACTIVATED")
    }

    @Test
    fun `RF22_aRequestAlreadyDueIsStoredAsExpiredAndNotCountedAsClosed`() {
        val student = fixtures.monthlyStudent(slot)
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2001, 2, 5))
        val request = fixtures.makeupRequest(student, absence, slot, targetDate = LocalDate.of(2001, 3, 1))

        assertThat(cancellation.closeOpenRequest(student, RequestCloseReason.WITHDRAWAL, LocalDateTime.of(2001, 3, 1, 19, 0), at)).isFalse()

        assertThat(requestRow(request)).containsEntry("close_reason", "EXPIRED")
    }
}
