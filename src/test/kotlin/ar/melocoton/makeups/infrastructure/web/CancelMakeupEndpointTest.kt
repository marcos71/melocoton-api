package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.payments.infrastructure.web.PaymentApi
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate

/**
 * Cancelling a make-up (CU-09, RF-18, RF-19, RN-08, DI-22). The clock is fixed at Thursday 2026-11-19, 12:00 in
 * Buenos Aires, so a lesson on Friday at 12:00 is exactly 24 hours ahead. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class CancelMakeupEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val friday = LocalDate.of(2026, 11, 20)

    private class Makeup(val studentId: Long, val bookingId: Long, val requestId: Long, val originalId: Long, val siblingId: Long, val slotId: Long)

    private fun slotStartingAt(time: String): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time, active) VALUES (5, ?::time, '20:00', true) RETURNING id",
        Long::class.java, time,
    )!!

    private fun makeup(startTime: String): Makeup {
        val slot = slotStartingAt(startTime)
        val studentId = api.monthlyStudent()
        val original = fixtures.booking(studentId, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 9))
        val sibling = fixtures.booking(studentId, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 16))
        val booking = fixtures.booking(studentId, slot, type = "MAKEUP", originalBookingId = original, date = friday)
        val request = fixtures.makeupRequest(studentId, original, slot, status = "APPROVED", makeupBookingId = booking, targetDate = friday)
        return Makeup(studentId, booking, request, original, sibling, slot)
    }

    private fun status(bookingId: Long) = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, bookingId)

    private fun occupancy(slotId: Long) = jdbc.queryForObject(
        "SELECT count(*) FROM booking WHERE slot_id = ? AND lesson_date = ? AND status IN ('SCHEDULED', 'PRESENT')",
        Int::class.java, slotId, friday,
    )!!

    @Test
    fun `CP07_cancellingWith24HoursRestoresTheEntitlement`() {
        val makeup = makeup("12:00")

        api.post(api.studentSession(makeup.studentId), "/students/me/bookings/${makeup.bookingId}/cancel").andExpect {
            status { isOk() }
            jsonPath("$.entitlementRestored") { value(true) }
            jsonPath("$.booking.status") { value("CANCELLED") }
        }

        assertThat(status(makeup.bookingId)).isEqualTo("CANCELLED")
        assertThat(status(makeup.originalId)).isEqualTo("ABSENT_RECOVERABLE")
        assertThat(status(makeup.siblingId)).isEqualTo("ABSENT_RECOVERABLE")
        val request = jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", makeup.requestId)
        assertThat(request["status"]).isEqualTo("CANCELLED")
        assertThat(request["close_reason"]).isEqualTo("BOOKING_CANCELLED")
        assertThat(occupancy(makeup.slotId)).isZero()
    }

    @Test
    fun `DI22_lateCancellationWithoutConfirmationIs409AndChangesNothing`() {
        val makeup = makeup("11:59")

        api.post(api.studentSession(makeup.studentId), "/students/me/bookings/${makeup.bookingId}/cancel").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("late_cancellation_not_confirmed") }
            jsonPath("$.error.details.requiresConfirmation") { value(true) }
        }

        assertThat(status(makeup.bookingId)).isEqualTo("SCHEDULED")
        assertThat(status(makeup.originalId)).isEqualTo("ABSENT_RECOVERABLE")
        assertThat(jdbc.queryForObject("SELECT status FROM makeup_request WHERE id = ?", String::class.java, makeup.requestId))
            .isEqualTo("APPROVED")
    }

    @Test
    fun `DI22_resendingWithAcceptLateCancellationLosesTheOriginal`() {
        val makeup = makeup("11:59")

        api.post(
            api.studentSession(makeup.studentId), "/students/me/bookings/${makeup.bookingId}/cancel",
            mapOf("acceptLateCancellation" to true),
        ).andExpect {
            status { isOk() }
            jsonPath("$.entitlementRestored") { value(false) }
            jsonPath("$.booking.lateCancellation") { value(true) }
        }

        assertThat(status(makeup.originalId)).isEqualTo("NOT_RECOVERABLE")
        assertThat(status(makeup.siblingId)).isEqualTo("NOT_RECOVERABLE")
        val request = jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", makeup.requestId)
        assertThat(request["status"]).isEqualTo("CANCELLED")
        assertThat(request["close_reason"]).isEqualTo("BOOKING_CANCELLED")
        assertThat(occupancy(makeup.slotId)).isZero()
    }

    @Test
    fun `RN01_lateCancellationLosesTheMonthsOtherAbsences`() {
        val makeup = makeup("11:59")
        val otherMonth = fixtures.booking(makeup.studentId, makeup.slotId, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 9, 11))

        api.post(
            api.studentSession(makeup.studentId), "/students/me/bookings/${makeup.bookingId}/cancel",
            mapOf("acceptLateCancellation" to true),
        ).andExpect { status { isOk() } }

        assertThat(status(makeup.originalId)).isEqualTo("NOT_RECOVERABLE")
        assertThat(status(makeup.siblingId)).isEqualTo("NOT_RECOVERABLE")
        assertThat(status(otherMonth)).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `RF19_theTeacherCancelsWithTheSameRule`() {
        val makeup = makeup("11:59")

        api.post(api.lead(), "/bookings/${makeup.bookingId}/cancel").andExpect {
            status { isConflict() }
            jsonPath("$.error.details.requiresConfirmation") { value(true) }
        }
        api.post(api.lead(), "/bookings/${makeup.bookingId}/cancel", mapOf("acceptLateCancellation" to true)).andExpect {
            status { isOk() }
        }

        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM booking WHERE id = ?", String::class.java, makeup.bookingId))
            .isEqualTo("TEACHER")
        assertThat(status(makeup.originalId)).isEqualTo("NOT_RECOVERABLE")
    }

    @Test
    fun `RF18_cancellingAfterTheStartIs409`() {
        val makeup = makeup("11:00")
        jdbc.update("UPDATE booking SET lesson_date = ? WHERE id = ?", LocalDate.of(2026, 11, 19), makeup.bookingId)

        api.post(api.studentSession(makeup.studentId), "/students/me/bookings/${makeup.bookingId}/cancel").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("lesson_already_started") }
        }

        assertThat(status(makeup.bookingId)).isEqualTo("SCHEDULED")
    }

    @Test
    fun `RF18_aFixedBookingCannotBeCancelledHere`() {
        val makeup = makeup("12:00")

        api.post(api.studentSession(makeup.studentId), "/students/me/bookings/${makeup.siblingId}/cancel").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("status_conflict") }
        }

        assertThat(status(makeup.siblingId)).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `RF18_anotherStudentsBookingIs404`() {
        val makeup = makeup("12:00")

        api.post(api.studentSession(api.monthlyStudent()), "/students/me/bookings/${makeup.bookingId}/cancel").andExpect {
            status { isNotFound() }
        }

        assertThat(status(makeup.bookingId)).isEqualTo("SCHEDULED")
    }
}
