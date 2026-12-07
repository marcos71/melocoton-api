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
 * Withdrawing students as the lead teacher (CU-11, RF-21, RF-22, RN-09, DI-68, DI-111). The clock is fixed at Thursday
 * 2026-11-19, 12:00 in Buenos Aires; the fixture slots are on Tuesdays at 18:00 unless said otherwise. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class WithdrawalEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val lead = api.lead()
    private val tuesday = LocalDate.of(2026, 11, 24)

    private fun statusOf(bookingId: Long) = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, bookingId)

    private fun reasonOf(bookingId: Long) =
        jdbc.queryForObject("SELECT cancellation_reason FROM booking WHERE id = ?", String::class.java, bookingId)

    private fun requestRow(id: Long) = jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", id)

    private fun auditRows(studentId: Long) = jdbc.queryForList("SELECT * FROM student_audit WHERE student_id = ?", studentId)

    private fun ResultActionsDsl.isError(expected: Int, code: String) = andExpect {
        status { isEqualTo(expected) }
        jsonPath("$.error.code") { value(code) }
    }

    private fun slotStartingAt(time: String): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (4, ?::time, '20:00') RETURNING id", Long::class.java, time,
    )!!

    private class Scenario(val student: Long, val slot: Long, val fixed: List<Long>, val makeup: Long, val makeupRequest: Long, val pendingRequest: Long)

    /**
     * A monthly student with 3 future fixed bookings (24/11, 1/12, 8/12), 1 scheduled make-up (15/12), an open request
     * targeting [openRequestDate] and 2 unfinished pieces.
     */
    private fun scenario(openRequestDate: LocalDate = LocalDate.of(2026, 12, 8)): Scenario {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val fixed = (0L..2L).map { fixtures.booking(student, slot, date = tuesday.plusWeeks(it)) }
        val absence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 27))
        val makeup = fixtures.booking(student, slot, type = "MAKEUP", originalBookingId = absence, date = LocalDate.of(2026, 12, 15))
        val makeupRequest = fixtures.makeupRequest(student, absence, slot, status = "APPROVED", makeupBookingId = makeup, targetDate = LocalDate.of(2026, 12, 15))
        val otherAbsence = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 3))
        val pending = fixtures.makeupRequest(student, otherAbsence, slot, targetDate = openRequestDate)
        fixtures.piece(student, status = "IN_PROGRESS")
        fixtures.piece(student, status = "GLAZED")
        return Scenario(student, slot, fixed, makeup, makeupRequest, pending)
    }

    private fun payCurrentMonth(student: Long) = api.record(lead, api.monthlyFee(student, "2026-11")).andExpect { status { isCreated() } }

    @Test
    fun `CP15_withdrawalAppliesRn09InOneTransaction`() {
        val s = scenario()
        val studentSession = api.studentSession(s.student)

        api.post(lead, "/students/${s.student}/withdraw", mapOf("reason" to "Se mudó")).andExpect {
            status { isOk() }
            jsonPath("$.student.active") { value(false) }
            jsonPath("$.student.fixedSlot") { doesNotExist() }
            jsonPath("$.cancelled.fixedBookings") { value(3) }
            jsonPath("$.cancelled.makeupBookings") { value(1) }
            jsonPath("$.cancelled.dropInBookings") { value(0) }
            jsonPath("$.cancelled.makeupRequests") { value(1) }
        }

        assertThat(jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, s.student)).isFalse()
        (s.fixed + s.makeup).forEach {
            assertThat(statusOf(it)).isEqualTo("CANCELLED")
            assertThat(reasonOf(it)).isEqualTo("WITHDRAWAL")
        }
        assertThat(requestRow(s.pendingRequest)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "WITHDRAWAL")
        assertThat(requestRow(s.makeupRequest)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "BOOKING_CANCELLED")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM piece WHERE student_id = ? AND status <> 'FINISHED' AND voided_at IS NULL", Int::class.java, s.student)).isEqualTo(2)
        val audit = auditRows(s.student).single()
        assertThat(audit["event"]).isEqualTo("WITHDRAWAL")
        assertThat(audit["reason"]).isEqualTo("Se mudó")
        assertThat(audit["closed_span_start"].toString()).isEqualTo("2026-09-01")
        assertThat(audit["closed_span_end"].toString()).isEqualTo("2026-11-18")
        // An inactive account has no session: the token it had stops working (login is rejected by RF-45, DI-30).
        api.get(studentSession, "/students/me/withdrawal-requests").andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `RF21_applyingARequestMarksItApplied`() {
        val s = scenario()
        val requestId = api.jsonOf(api.post(api.studentSession(s.student), "/students/me/withdrawal-requests", mapOf("reason" to "Trabajo")))["id"].asLong()

        api.get(lead, "/withdrawal-requests/$requestId").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("PENDING") }
            jsonPath("$.student.id") { value(s.student) }
            jsonPath("$.student.phone") { value("1100000000") }
            jsonPath("$.impact.fixedBookings.length()") { value(3) }
        }
        api.post(lead, "/withdrawal-requests/$requestId/apply").andExpect {
            status { isOk() }
            jsonPath("$.request.status") { value("APPLIED") }
            jsonPath("$.cancelled.fixedBookings") { value(3) }
        }

        val row = jdbc.queryForMap("SELECT status, resolved_by FROM withdrawal_request WHERE id = ?", requestId)
        assertThat(row["status"]).isEqualTo("APPLIED")
        assertThat(row["resolved_by"]).isEqualTo(lead.userId)
        val audit = auditRows(s.student).single()
        assertThat(audit["withdrawal_request_id"]).isEqualTo(requestId)
        assertThat(audit["reason"]).isEqualTo("Trabajo")
        api.get(lead, "/withdrawal-requests/$requestId").andExpect {
            jsonPath("$.status") { value("APPLIED") }
            jsonPath("$.impact") { doesNotExist() }
        }
        api.post(lead, "/withdrawal-requests/$requestId/apply").isError(409, "status_conflict")
    }

    @Test
    fun `RF21_directWithdrawalAppliesThePendingRequest`() {
        val s = scenario()
        val requestId = api.jsonOf(api.post(api.studentSession(s.student), "/students/me/withdrawal-requests"))["id"].asLong()

        api.post(lead, "/students/${s.student}/withdraw").andExpect { status { isOk() } }

        assertThat(jdbc.queryForObject("SELECT status FROM withdrawal_request WHERE id = ?", String::class.java, requestId)).isEqualTo("APPLIED")
        assertThat(auditRows(s.student).single()["withdrawal_request_id"]).isEqualTo(requestId)
    }

    @Test
    fun `RF21_applyingARequestAlreadyAppliedByADirectWithdrawalSaysItWasResolved`() {
        val s = scenario()
        val requestId = api.jsonOf(api.post(api.studentSession(s.student), "/students/me/withdrawal-requests"))["id"].asLong()
        api.post(lead, "/students/${s.student}/withdraw").andExpect { status { isOk() } }

        api.post(lead, "/withdrawal-requests/$requestId/apply").isError(409, "status_conflict")
            .andExpect { jsonPath("$.error.message") { value("La solicitud de baja ya fue resuelta.") } }
    }

    @Test
    fun `CU11_dropInStudentWithdrawalCancelsFutureDropInsAndKeepsPayments`() {
        val slot = fixtures.slot()
        val student = api.dropInStudent()
        val paid = fixtures.booking(student, slot, type = "DROP_IN", date = tuesday)
        val unpaid = fixtures.booking(student, slot, type = "DROP_IN", date = tuesday.plusWeeks(1))
        api.record(lead, api.dropInClass(student, paid)).andExpect { status { isCreated() } }

        api.post(lead, "/students/$student/withdraw").andExpect {
            status { isOk() }
            jsonPath("$.cancelled.dropInBookings") { value(2) }
            jsonPath("$.cancelled.fixedBookings") { value(0) }
        }

        assertThat(listOf(paid, unpaid).map { statusOf(it) }).containsOnly("CANCELLED")
        assertThat(api.paymentCount(student)).isEqualTo(1)
        assertThat(auditRows(student).single()["closed_span_start"]).isNull()
    }

    @Test
    fun `RF22_startedLessonTodayIsNotCancelled`() {
        val startedSlot = slotStartingAt("10:00")
        val laterSlot = slotStartingAt("18:00")
        val student = fixtures.monthlyStudent(startedSlot, startDate = LocalDate.of(2026, 9, 1))
        val today = LocalDate.of(2026, 11, 19)
        val started = fixtures.booking(student, startedSlot, date = today)
        val later = fixtures.booking(student, laterSlot, date = today)

        api.post(lead, "/students/$student/withdraw").andExpect { status { isOk() } }

        assertThat(statusOf(started)).isEqualTo("SCHEDULED")
        assertThat(statusOf(later)).isEqualTo("CANCELLED")
    }

    @Test
    fun `RF22_absencesAreKept`() {
        val s = scenario()

        api.post(lead, "/students/${s.student}/withdraw").andExpect { status { isOk() } }

        assertThat(jdbc.queryForList("SELECT status FROM booking WHERE student_id = ? AND type = 'FIXED' AND status LIKE 'ABSENT%'", String::class.java, s.student))
            .containsExactly("ABSENT_RECOVERABLE", "ABSENT_RECOVERABLE")
    }

    @Test
    fun `DI68_withdrawalClearsTheFixedSlot`() {
        val s = scenario()

        api.post(lead, "/students/${s.student}/withdraw").andExpect { status { isOk() } }

        assertThat(jdbc.queryForObject("SELECT fixed_slot_id FROM student WHERE user_id = ?", Long::class.javaObjectType, s.student)).isNull()
        assertThat(jdbc.queryForObject("SELECT enrollment_type FROM student WHERE user_id = ?", String::class.java, s.student)).isEqualTo("MONTHLY")
    }

    @Test
    fun `CU11_impactListsPiecesOwedMonthsAndCurrentMonthPaid`() {
        val s = scenario()
        api.record(lead, api.monthlyFee(s.student, "2026-11")).andExpect { status { isCreated() } }

        api.get(lead, "/students/${s.student}/withdrawal-impact").andExpect {
            status { isOk() }
            jsonPath("$.name") { value("Test") }
            // The month is paid: the withdrawal would be scheduled for 1/12, so the 24/11 lesson is kept (DI-187, DI-189).
            jsonPath("$.fixedBookings.length()") { value(2) }
            jsonPath("$.makeupBookings.length()") { value(1) }
            jsonPath("$.dropInBookings.length()") { value(0) }
            jsonPath("$.openMakeupRequest.requestId") { value(s.pendingRequest) }
            jsonPath("$.unfinishedPieces.length()") { value(2) }
            jsonPath("$.owedMonths.length()") { value(2) }
            jsonPath("$.owedMonths[0]") { value("2026-09") }
            jsonPath("$.currentMonthPaid") { value(true) }
            jsonPath("$.pendingWithdrawalRequestId") { doesNotExist() }
        }
        // Reading changes nothing.
        assertThat(jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, s.student)).isTrue()
    }

    @Test
    fun `RF21_withdrawingAnInactiveStudentIsAConflict`() {
        val student = api.monthlyStudent(active = false)

        api.post(lead, "/students/$student/withdraw").isError(409, "status_conflict")
        api.get(lead, "/students/$student/withdrawal-impact").isError(409, "status_conflict")
    }

    @Test
    fun `RF21_unknownStudentAndRequestAreNotFound`() {
        api.post(lead, "/students/-1/withdraw").isError(404, "not_found")
        api.get(lead, "/withdrawal-requests/-1").isError(404, "not_found")
        api.post(lead, "/withdrawal-requests/-1/apply").isError(404, "not_found")
    }

    @Test
    fun `RF21_onlyTheLeadTeacherWithdraws`() {
        val s = scenario()

        api.post(api.assistant(), "/students/${s.student}/withdraw").andExpect { status { isForbidden() } }
        api.post(api.studentSession(s.student), "/withdrawal-requests/1/apply").andExpect { status { isForbidden() } }
    }

    @Test
    fun `DI111_aPaidUpFutureStartClosesNoSpan`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 11, 25))

        api.post(lead, "/students/$student/withdraw").andExpect { status { isOk() } }

        assertThat(auditRows(student).single()["closed_span_start"]).isNull()
    }

    @Test
    fun `RF21_DI187_paidMonthSchedulesWithdrawal`() {
        val s = scenario()
        payCurrentMonth(s.student)

        api.post(lead, "/students/${s.student}/withdraw", mapOf("reason" to "Se mudó")).andExpect {
            status { isOk() }
            jsonPath("$.effectiveDate") { value("2026-12-01") }
            jsonPath("$.student.active") { value(true) }
            jsonPath("$.student.withdrawalEffectiveDate") { value("2026-12-01") }
            jsonPath("$.student.fixedSlot.id") { value(s.slot) }
            jsonPath("$.cancelled.fixedBookings") { value(2) }
            jsonPath("$.cancelled.makeupBookings") { value(1) }
            jsonPath("$.cancelled.makeupRequests") { value(1) }
        }

        assertThat(jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, s.student)).isTrue()
        assertThat(jdbc.queryForObject("SELECT fixed_slot_id FROM student WHERE user_id = ?", Long::class.javaObjectType, s.student)).isEqualTo(s.slot)
        assertThat(statusOf(s.fixed[0])).isEqualTo("SCHEDULED")
        (s.fixed.drop(1) + s.makeup).forEach {
            assertThat(statusOf(it)).isEqualTo("CANCELLED")
            assertThat(reasonOf(it)).isEqualTo("WITHDRAWAL")
        }
        assertThat(requestRow(s.pendingRequest)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "WITHDRAWAL")
        assertThat(requestRow(s.makeupRequest)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "BOOKING_CANCELLED")
        val audit = auditRows(s.student).single()
        assertThat(audit["event"]).isEqualTo("WITHDRAWAL_SCHEDULED")
        assertThat(audit["withdrawal_effective_date"].toString()).isEqualTo("2026-12-01")
        assertThat(audit["reason"]).isEqualTo("Se mudó")
        assertThat(audit["closed_span_start"]).isNull()
        api.get(lead, "/students/${s.student}").andExpect { jsonPath("$.withdrawalEffectiveDate") { value("2026-12-01") } }
    }

    @Test
    fun `RF21_DI187_anOpenRequestForALessonBeforeTheDateStaysOpen`() {
        val s = scenario(openRequestDate = tuesday)
        payCurrentMonth(s.student)

        api.post(lead, "/students/${s.student}/withdraw").andExpect { status { isOk() } }

        assertThat(requestRow(s.pendingRequest)).containsEntry("status", "PENDING")
    }

    @Test
    fun `RF21_DI187_applyRequestWithPaidMonthSchedules`() {
        val s = scenario()
        payCurrentMonth(s.student)
        val requestId = api.jsonOf(api.post(api.studentSession(s.student), "/students/me/withdrawal-requests", mapOf("reason" to "Trabajo")))["id"].asLong()

        api.post(lead, "/withdrawal-requests/$requestId/apply").andExpect {
            status { isOk() }
            jsonPath("$.request.status") { value("APPLIED") }
            jsonPath("$.effectiveDate") { value("2026-12-01") }
            jsonPath("$.cancelled.fixedBookings") { value(2) }
        }

        assertThat(jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, s.student)).isTrue()
        val audit = auditRows(s.student).single()
        assertThat(audit["event"]).isEqualTo("WITHDRAWAL_SCHEDULED")
        assertThat(audit["withdrawal_request_id"]).isEqualTo(requestId)
    }

    @Test
    fun `RF21_unpaidMonthWithdrawsImmediately`() {
        val s = scenario()

        api.post(lead, "/students/${s.student}/withdraw").andExpect {
            status { isOk() }
            jsonPath("$.effectiveDate") { doesNotExist() }
            jsonPath("$.student.active") { value(false) }
            jsonPath("$.student.withdrawalEffectiveDate") { doesNotExist() }
        }

        assertThat(auditRows(s.student).single()["event"]).isEqualTo("WITHDRAWAL")
    }

    @Test
    fun `RF21_DI187_scheduledStudentCannotBeWithdrawnAgain`() {
        val s = scenario()
        payCurrentMonth(s.student)
        api.post(lead, "/students/${s.student}/withdraw").andExpect { status { isOk() } }

        api.post(lead, "/students/${s.student}/withdraw").isError(409, "withdrawal_scheduled")
            .andExpect { jsonPath("$.error.message") { value("El alumno tiene una baja programada para el 1/12/2026.") } }
        assertThat(auditRows(s.student)).hasSize(1)
    }

    @Test
    fun `CU11_DI187_impactSplitsKeptAndCancelled`() {
        val s = scenario(openRequestDate = tuesday)
        payCurrentMonth(s.student)

        api.get(lead, "/students/${s.student}/withdrawal-impact").andExpect {
            status { isOk() }
            jsonPath("$.effectiveDate") { value("2026-12-01") }
            jsonPath("$.keptBookings.length()") { value(1) }
            jsonPath("$.keptBookings[0].bookingId") { value(s.fixed[0]) }
            jsonPath("$.fixedBookings.length()") { value(2) }
            jsonPath("$.makeupBookings.length()") { value(1) }
            jsonPath("$.openMakeupRequest") { doesNotExist() }
            jsonPath("$.keptMakeupRequest.requestId") { value(s.pendingRequest) }
        }
    }

    @Test
    fun `CU11_DI187_impactImmediateHasNullEffectiveDate`() {
        val s = scenario()

        api.get(lead, "/students/${s.student}/withdrawal-impact").andExpect {
            status { isOk() }
            jsonPath("$.effectiveDate") { doesNotExist() }
            jsonPath("$.keptBookings.length()") { value(0) }
            jsonPath("$.keptMakeupRequest") { doesNotExist() }
            jsonPath("$.fixedBookings.length()") { value(3) }
            jsonPath("$.openMakeupRequest.requestId") { value(s.pendingRequest) }
        }
    }

    @Test
    fun `CU11_DI187_impactOfScheduledStudentIs409`() {
        val s = scenario()
        payCurrentMonth(s.student)
        api.post(lead, "/students/${s.student}/withdraw").andExpect { status { isOk() } }

        api.get(lead, "/students/${s.student}/withdrawal-impact").isError(409, "withdrawal_scheduled")
    }
}
