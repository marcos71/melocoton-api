package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.bookings.domain.RollingWindow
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
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.YearMonth

/**
 * The lead teacher answering a make-up request, end to end (CU-08; RF-16, RF-17; DI-146, DI-153, DI-156).
 * The clock is fixed at Thursday 2026-11-19, 12:00 in Buenos Aires. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class ResolveMakeupRequestEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val absenceSlot = fixtures.slot()
    private val fridaySlot = slotOn(dayOfWeek = 5)
    private val friday = LocalDate.of(2026, 11, 20)
    private val nextFriday = LocalDate.of(2026, 11, 27)
    private val lead = api.lead()

    private fun slotOn(dayOfWeek: Int, active: Boolean = true): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time, active) VALUES (?, '18:00', '20:00', ?) RETURNING id",
        Long::class.java, dayOfWeek, active,
    )!!

    private fun student(paidNovember: Boolean = true): Long = api.monthlyStudent(start = LocalDate.of(2026, 10, 1)).also { id ->
        fixtures.monthlyFeePayment(id, YearMonth.of(2026, 10))
        if (paidNovember) fixtures.monthlyFeePayment(id, YearMonth.of(2026, 11))
    }

    private fun pendingRequest(
        studentId: Long = student(),
        targetDate: LocalDate = friday,
        createdAt: OffsetDateTime = OffsetDateTime.ofInstant(FixedClockTestConfig.NOW, ZoneOffset.UTC),
    ): Long {
        val absence = fixtures.booking(studentId, absenceSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 29))
        return fixtures.makeupRequest(studentId, absence, fridaySlot, targetDate = targetDate, createdAt = createdAt)
    }

    private fun occupancy(slot: Long, date: LocalDate) = jdbc.queryForObject(
        "SELECT count(*) FROM booking WHERE slot_id = ? AND lesson_date = ? AND status IN ('SCHEDULED', 'PRESENT')",
        Int::class.java, slot, date,
    )!!

    private fun fill(date: LocalDate) = repeat(12) { fixtures.booking(student(), fridaySlot, date = date) }

    private fun storedStatus(request: Long) =
        jdbc.queryForObject("SELECT status FROM makeup_request WHERE id = ?", String::class.java, request)

    private fun counterProposeBody(slot: Long = fridaySlot, date: LocalDate = nextFriday) =
        mapOf("proposedSlotId" to slot, "proposedDate" to date.toString())

    @Test
    fun `RF17_approvingCreatesAScheduledMakeupAndReservesTheMonth`() {
        val studentId = student()
        val request = pendingRequest(studentId)
        val before = occupancy(fridaySlot, friday)

        val response = api.jsonOf(api.post(lead, "/makeup-requests/$request/approve").andExpect { status { isOk() } })

        val makeupId = response["makeupBookingId"].asLong()
        assertThat(response["status"].asString()).isEqualTo("APPROVED")
        assertThat(occupancy(fridaySlot, friday)).isEqualTo(before + 1)
        val booking = jdbc.queryForMap("SELECT type, status, student_id FROM booking WHERE id = ?", makeupId)
        assertThat(booking["type"]).isEqualTo("MAKEUP")
        assertThat(booking["status"]).isEqualTo("SCHEDULED")
        assertThat(booking["student_id"]).isEqualTo(studentId)
        api.get(api.studentSession(studentId), "/students/me/makeup-candidates").andExpect {
            status { isOk() }
            jsonPath("$[0].entitlementStatus") { value("RESERVED") }
        }
    }

    @Test
    fun `RN13_arrearsDoNotBlockAnApproval`() {
        val request = pendingRequest(student(paidNovember = false))

        api.post(lead, "/makeup-requests/$request/approve").andExpect { status { isOk() } }
    }

    @Test
    fun `CU08_4a_approvingAFullLessonIs409AndChangesNothing`() {
        val request = pendingRequest()
        fill(friday)

        api.post(lead, "/makeup-requests/$request/approve").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("capacity_full") }
        }

        assertThat(storedStatus(request)).isEqualTo("PENDING")
        assertThat(occupancy(fridaySlot, friday)).isEqualTo(12)
    }

    @Test
    fun `DI146_approvalRechecksTheHorizonFromTheRequestDate`() {
        val request = pendingRequest(createdAt = OffsetDateTime.parse("2026-08-01T12:00:00Z"))

        api.post(lead, "/makeup-requests/$request/approve").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("invalid_target") }
        }

        assertThat(storedStatus(request)).isEqualTo("PENDING")
    }

    @Test
    fun `RF16_rejectingNeedsAReason`() {
        val request = pendingRequest()

        api.post(lead, "/makeup-requests/$request/reject", mapOf("reason" to "  ")).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("validation_error") }
        }
        assertThat(storedStatus(request)).isEqualTo("PENDING")

        api.post(lead, "/makeup-requests/$request/reject", mapOf("reason" to "No hay lugar")).andExpect {
            status { isOk() }
            jsonPath("$.status") { value("REJECTED") }
            jsonPath("$.reason") { value("No hay lugar") }
        }
    }

    @Test
    fun `RF16_counterProposingDoesNotChangeOccupancy`() {
        val request = pendingRequest()
        val before = occupancy(fridaySlot, nextFriday)

        api.post(lead, "/makeup-requests/$request/counter-propose", counterProposeBody()).andExpect {
            status { isOk() }
            jsonPath("$.status") { value("COUNTER_PROPOSED") }
            jsonPath("$.proposed.lessonDate") { value("2026-11-27") }
        }

        assertThat(occupancy(fridaySlot, nextFriday)).isEqualTo(before)
    }

    @Test
    fun `DI146_counterProposalBeyond60DaysIsAccepted`() {
        val request = pendingRequest()

        api.post(lead, "/makeup-requests/$request/counter-propose", counterProposeBody(date = LocalDate.of(2027, 2, 5)))
            .andExpect { status { isOk() } }
    }

    private fun assignFixedSlot(studentId: Long, slotId: Long) {
        jdbc.update("UPDATE student SET fixed_slot_id = ? WHERE user_id = ?", slotId, studentId)
    }

    // One week past the end of the rolling window (2027-01-31): a Tuesday and a Thursday.
    private val tuesdayBeyondTheWindow = RollingWindow.endDate(FixedClockTestConfig.TODAY, 60).plusDays(2)
    private val thursdayBeyondTheWindow = tuesdayBeyondTheWindow.plusDays(2)

    @Test
    fun `DI165_counterProposingTheStudentsOwnFixedSlotBeyondTheWindowIsInvalidTarget`() {
        val studentId = student()
        assignFixedSlot(studentId, absenceSlot)
        val request = pendingRequest(studentId)

        api.post(lead, "/makeup-requests/$request/counter-propose", counterProposeBody(absenceSlot, tuesdayBeyondTheWindow)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("invalid_target") }
        }

        assertThat(storedStatus(request)).isEqualTo("PENDING")
    }

    @Test
    fun `DI165_counterProposingAnotherSlotOnTheFixedWeekdayBeyondTheWindowIsInvalidTarget`() {
        val studentId = student()
        assignFixedSlot(studentId, absenceSlot)
        val request = pendingRequest(studentId)
        val otherTuesday = slotOn(dayOfWeek = 2)

        api.post(lead, "/makeup-requests/$request/counter-propose", counterProposeBody(otherTuesday, tuesdayBeyondTheWindow)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("invalid_target") }
        }

        assertThat(storedStatus(request)).isEqualTo("PENDING")
    }

    @Test
    fun `DI146_counterProposingBeyondTheWindowOnAnotherWeekdayIsStillAccepted`() {
        val studentId = student()
        assignFixedSlot(studentId, absenceSlot)
        val request = pendingRequest(studentId)
        val thursday = slotOn(dayOfWeek = 4)

        api.post(lead, "/makeup-requests/$request/counter-propose", counterProposeBody(thursday, thursdayBeyondTheWindow)).andExpect {
            status { isOk() }
            jsonPath("$.status") { value("COUNTER_PROPOSED") }
        }
    }

    @Test
    fun `RF16_counterProposalToAFullLessonIs409`() {
        val request = pendingRequest()
        fill(nextFriday)

        api.post(lead, "/makeup-requests/$request/counter-propose", counterProposeBody()).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("capacity_full") }
        }

        assertThat(storedStatus(request)).isEqualTo("PENDING")
    }

    @Test
    fun `RF16_counterProposalToAnInvalidLessonIs409`() {
        val request = pendingRequest()
        val inactive = slotOn(dayOfWeek = 5, active = false)

        api.post(lead, "/makeup-requests/$request/counter-propose", counterProposeBody(slot = inactive)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("invalid_target") }
        }
    }

    @Test
    fun `RF16_aResolvedRequestCannotBeResolvedAgain`() {
        val request = pendingRequest()
        api.post(lead, "/makeup-requests/$request/reject", mapOf("reason" to "No")).andExpect { status { isOk() } }

        api.post(lead, "/makeup-requests/$request/approve").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("status_conflict") }
        }
    }

    @Test
    fun `CU08_detailShowsTheStudentFreeSpotsAndTheStandingWithoutBlocking`() {
        val studentId = student(paidNovember = false)
        jdbc.update("UPDATE app_user SET name = ? WHERE id = ?", "Ana Perez", studentId)
        val request = pendingRequest(studentId)

        api.get(lead, "/makeup-requests/$request").andExpect {
            status { isOk() }
            jsonPath("$.request.status") { value("PENDING") }
            jsonPath("$.student.id") { value(studentId) }
            jsonPath("$.student.name") { value("Ana Perez") }
            jsonPath("$.freeSpots") { value(12) }
            jsonPath("$.standing.standing") { value("IN_ARREARS") }
            jsonPath("$.standing.owedMonths[0]") { value("2026-11") }
        }
    }

    @Test
    fun `DI142_detailOfAnOverbookedLessonShowsZeroFreeSpots`() {
        val request = pendingRequest()
        fill(friday)
        fixtures.booking(student(), fridaySlot, date = friday)

        api.get(lead, "/makeup-requests/$request").andExpect {
            status { isOk() }
            jsonPath("$.freeSpots") { value(0) }
        }
    }

    @Test
    fun `DI156_targetOptionsListLessonsUpToTheHorizonForAPendingRequestOnly`() {
        val request = pendingRequest()
        fill(nextFriday)

        val options = api.jsonOf(api.get(lead, "/makeup-requests/$request/target-options").andExpect { status { isOk() } })
        val fridays = options["lessons"].filter { it["slotId"].asLong() == fridaySlot }.map { it["lessonDate"].asString() }
        assertThat(options["horizonEnd"].asString()).isEqualTo("2027-01-18")
        assertThat(fridays).contains("2026-11-20", "2026-12-04").doesNotContain("2026-11-27", "2027-01-22")

        api.post(lead, "/makeup-requests/$request/counter-propose", counterProposeBody(date = LocalDate.of(2026, 12, 4)))
        api.get(lead, "/makeup-requests/$request/target-options").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("status_conflict") }
        }
    }

    @Test
    fun `RF47_theAssistantTeacherCannotResolveRequests`() {
        val request = pendingRequest()

        api.post(api.assistant(), "/makeup-requests/$request/approve").andExpect { status { isForbidden() } }
    }
}
