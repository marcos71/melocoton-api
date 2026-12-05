package ar.melocoton.students.infrastructure.web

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
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate

/**
 * Changing a student's enrollment type as the lead teacher (CU-02 M1, RF-05, D-26, DI-136, DI-111). The clock is fixed at
 * Thursday 2026-11-19, 12:00 in Buenos Aires; the fixture slot is on Tuesdays at 18:00. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class EnrollmentChangeEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val lead = api.lead()
    private val tuesday = LocalDate.of(2026, 11, 24)

    private fun ResultActionsDsl.isError(expected: Int, code: String) = andExpect {
        status { isEqualTo(expected) }
        jsonPath("$.error.code") { value(code) }
    }

    private fun change(student: Long, to: String) = api.post(lead, "/students/$student/change-enrollment-type", mapOf("enrollmentType" to to))

    private fun bookingRow(id: Long) = jdbc.queryForMap("SELECT status, cancellation_reason, late_cancellation FROM booking WHERE id = ?", id)

    private fun withdrawalRequest(student: Long, status: String = "PENDING", closeReason: String? = null): Long = jdbc.queryForObject(
        """INSERT INTO withdrawal_request (student_id, status, created_by, created_at, close_reason, resolved_by, resolved_at)
           VALUES (?, ?, ?, '2026-11-10T12:00:00Z', ?, ?, CASE WHEN ? = 'PENDING' THEN NULL ELSE '2026-11-12T12:00:00Z'::timestamptz END)
           RETURNING id""",
        Long::class.javaObjectType, student, status, student, closeReason, lead.userId.takeIf { status != "PENDING" }, status,
    )!!

    private fun withdrawalRow(id: Long) =
        jdbc.queryForMap("SELECT status, close_reason, resolved_by, resolved_at FROM withdrawal_request WHERE id = ?", id)

    @Test
    fun `CP23_toDropInCancelsFixedBookingsMakeupAndRequestWithRefund`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val fixed = (0L..1L).map { fixtures.booking(student, slot, date = tuesday.plusWeeks(it)) }
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 27))
        val makeup = fixtures.booking(student, slot, type = "MAKEUP", originalBookingId = absence, date = LocalDate.of(2026, 12, 15))
        val approved = fixtures.makeupRequest(student, absence, slot, status = "APPROVED", makeupBookingId = makeup, targetDate = LocalDate.of(2026, 12, 15))
        val otherAbsence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 3))
        val open = fixtures.makeupRequest(student, otherAbsence, slot, targetDate = LocalDate.of(2026, 12, 8))

        change(student, "DROP_IN").andExpect {
            status { isOk() }
            jsonPath("$.student.enrollmentType") { value("DROP_IN") }
            jsonPath("$.student.fixedSlot") { doesNotExist() }
            jsonPath("$.cancelled.fixedBookings") { value(2) }
            jsonPath("$.cancelled.makeupBookings") { value(1) }
            jsonPath("$.cancelled.makeupRequests") { value(1) }
        }

        (fixed + makeup).forEach {
            assertThat(bookingRow(it)).containsEntry("status", "CANCELLED").containsEntry("cancellation_reason", "ENROLLMENT_CHANGE").containsEntry("late_cancellation", false)
        }
        assertThat(bookingRow(absence)).containsEntry("status", "ABSENT_RECOVERABLE")
        assertThat(bookingRow(otherAbsence)).containsEntry("status", "ABSENT_RECOVERABLE")
        assertThat(jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", open))
            .containsEntry("status", "CANCELLED").containsEntry("close_reason", "ENROLLMENT_CHANGE")
        assertThat(jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", approved))
            .containsEntry("status", "CANCELLED").containsEntry("close_reason", "BOOKING_CANCELLED")
    }

    @Test
    fun `DI190_toDropInClosesPendingWithdrawalRequest`() {
        val student = fixtures.monthlyStudent(fixtures.slot(), startDate = LocalDate.of(2026, 9, 1))
        val request = withdrawalRequest(student)

        api.get(lead, "/students/$student/enrollment-change-impact?to=DROP_IN").andExpect {
            status { isOk() }
            jsonPath("$.pendingWithdrawalRequest") { value(true) }
        }
        change(student, "DROP_IN").andExpect {
            status { isOk() }
            jsonPath("$.closedWithdrawalRequests") { value(1) }
        }

        assertThat(withdrawalRow(request)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "ENROLLMENT_CHANGE")
            .containsEntry("resolved_by", null)
        assertThat(withdrawalRow(request)["resolved_at"]).isNotNull()
        api.get(api.studentSession(student), "/students/me/withdrawal-requests").andExpect {
            status { isOk() }
            jsonPath("$.items[0].status") { value("CANCELLED") }
            jsonPath("$.items[0].closeReason") { value("ENROLLMENT_CHANGE") }
        }
    }

    @Test
    fun `DI190_toDropInLeavesResolvedWithdrawalRequestsUntouched`() {
        val student = fixtures.monthlyStudent(fixtures.slot(), startDate = LocalDate.of(2026, 9, 1))
        val cancelled = withdrawalRequest(student, status = "CANCELLED", closeReason = "CANCELLATION")
        val applied = withdrawalRequest(student, status = "APPLIED")
        val before = listOf(withdrawalRow(cancelled), withdrawalRow(applied))

        api.get(lead, "/students/$student/enrollment-change-impact?to=DROP_IN").andExpect {
            jsonPath("$.pendingWithdrawalRequest") { value(false) }
        }
        change(student, "DROP_IN").andExpect {
            status { isOk() }
            jsonPath("$.closedWithdrawalRequests") { value(0) }
        }

        assertThat(listOf(withdrawalRow(cancelled), withdrawalRow(applied))).isEqualTo(before)
    }

    @Test
    fun `RF05_toDropInIsAudited`() {
        val student = fixtures.monthlyStudent(fixtures.slot(), startDate = LocalDate.of(2026, 9, 1))

        change(student, "DROP_IN").andExpect { status { isOk() } }

        val audit = jdbc.queryForList("SELECT * FROM student_audit WHERE student_id = ?", student).single()
        assertThat(audit["event"]).isEqualTo("ENROLLMENT_CHANGE")
        assertThat(audit["enrollment_type"]).isEqualTo("DROP_IN")
        assertThat(audit["user_id"]).isEqualTo(lead.userId)
        assertThat(audit["closed_span_start"].toString()).isEqualTo("2026-09-01")
        assertThat(audit["closed_span_end"].toString()).isEqualTo("2026-11-18")
    }

    @Test
    fun `DI136_toMonthlyCancelsFutureDropInsAndKeepsThePayment`() {
        val slot = fixtures.slot()
        val student = api.dropInStudent()
        val prepaid = fixtures.booking(student, slot, type = "DROP_IN", date = tuesday)
        val unpaid = fixtures.booking(student, slot, type = "DROP_IN", date = tuesday.plusWeeks(1))
        api.record(lead, api.dropInClass(student, prepaid)).andExpect { status { isCreated() } }

        api.get(lead, "/students/$student/enrollment-change-impact?to=MONTHLY").andExpect {
            status { isOk() }
            jsonPath("$.dropInBookings.length()") { value(2) }
            jsonPath("$.dropInBookings[0].prepaid") { value(true) }
            jsonPath("$.dropInBookings[1].prepaid") { value(false) }
        }
        change(student, "MONTHLY").andExpect {
            status { isOk() }
            jsonPath("$.cancelled.dropInBookings") { value(2) }
        }

        listOf(prepaid, unpaid).forEach {
            assertThat(bookingRow(it)).containsEntry("status", "CANCELLED").containsEntry("cancellation_reason", "ENROLLMENT_CHANGE")
        }
        assertThat(api.paymentCount(student)).isEqualTo(1)
    }

    @Test
    fun `RF05_toMonthlySetsMonthlyStartDateToday`() {
        val student = api.dropInStudent()

        change(student, "MONTHLY").andExpect {
            status { isOk() }
            jsonPath("$.student.enrollmentType") { value("MONTHLY") }
        }

        val start = jdbc.queryForObject("SELECT monthly_start_date FROM student WHERE user_id = ?", LocalDate::class.java, student)
        assertThat(start).isEqualTo(LocalDate.of(2026, 11, 19))
        assertThat(jdbc.queryForList("SELECT closed_span_start FROM student_audit WHERE student_id = ?", student).single()["closed_span_start"]).isNull()
    }

    @Test
    fun `RF05_sameTypeIsAConflict`() {
        val student = api.monthlyStudent()

        change(student, "MONTHLY").isError(409, "status_conflict")
        api.get(lead, "/students/$student/enrollment-change-impact?to=MONTHLY").isError(409, "status_conflict")
    }

    @Test
    fun `RF05_inactiveStudentIsRejected`() {
        val student = api.monthlyStudent(active = false)

        change(student, "DROP_IN").isError(409, "student_inactive")
        api.get(lead, "/students/$student/enrollment-change-impact?to=DROP_IN").isError(409, "student_inactive")
    }
}
