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
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

/**
 * What a scheduled withdrawal blocks, shows and allows until the job applies it (DI-187). The clock is fixed at
 * Thursday 2026-11-19, 12:00 in Buenos Aires; the withdrawal is scheduled for 2026-12-01, so the last lesson is on
 * 2026-11-30. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class ScheduledWithdrawalEndpointTest(
    @Autowired private val mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val lead = api.lead()
    private val effectiveDate = LocalDate.of(2026, 12, 1)
    private val tuesdaySlot = fixtures.slot()
    private val fridaySlot = slotOn(dayOfWeek = 5)
    private val october = YearMonth.of(2026, 10)
    private val november = YearMonth.of(2026, 11)

    private fun slotOn(dayOfWeek: Int): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (?, '18:00', '20:00') RETURNING id", Long::class.java, dayOfWeek,
    )!!

    /** A monthly student since October, up to date, with the withdrawal scheduled for 1 December. */
    private fun scheduledStudent(slot: Long? = null): Long {
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 10, 1))
        fixtures.monthlyFeePayment(student, october)
        fixtures.monthlyFeePayment(student, november)
        jdbc.update("UPDATE student SET withdrawal_effective_date = ? WHERE user_id = ?", effectiveDate, student)
        return student
    }

    private fun ResultActionsDsl.isError(expected: Int, code: String) = andExpect {
        status { isEqualTo(expected) }
        jsonPath("$.error.code") { value(code) }
    }

    private fun absence(student: Long) = fixtures.booking(student, tuesdaySlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 27))

    private fun makeupBody(original: Long, date: LocalDate) =
        mapOf("originalBookingId" to original, "targetSlotId" to fridaySlot, "targetDate" to date.toString())

    @Test
    fun `DI187_assignFixedSlotWhileScheduledIs409`() {
        val student = scheduledStudent()

        mvc.put("/api/v1/students/$student/fixed-slot") {
            header(HttpHeaders.AUTHORIZATION, "Bearer ${lead.token}")
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(mapOf("slotId" to tuesdaySlot))
        }.isError(409, "withdrawal_scheduled")

        assertThat(jdbc.queryForObject("SELECT fixed_slot_id FROM student WHERE user_id = ?", Long::class.javaObjectType, student)).isNull()
    }

    @Test
    fun `DI187_enrollmentChangeAndItsPreviewWhileScheduledAre409`() {
        val student = scheduledStudent(tuesdaySlot)

        api.post(lead, "/students/$student/change-enrollment-type", mapOf("enrollmentType" to "DROP_IN")).isError(409, "withdrawal_scheduled")
        api.get(lead, "/students/$student/enrollment-change-impact?to=DROP_IN").isError(409, "withdrawal_scheduled")
    }

    @Test
    fun `DI191_slotDeactivationAppliesScheduledWithdrawal`() {
        val student = scheduledStudent(tuesdaySlot)
        val fixed = fixtures.booking(student, tuesdaySlot, date = LocalDate.of(2026, 11, 24))
        val absent = fixtures.booking(student, tuesdaySlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 27))
        val makeupBooking = fixtures.booking(student, fridaySlot, type = "MAKEUP", originalBookingId = absent, date = LocalDate.of(2026, 11, 27))
        val otherAbsence = fixtures.booking(student, tuesdaySlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 20))
        val request = fixtures.makeupRequest(student, otherAbsence, fridaySlot, targetDate = LocalDate.of(2026, 11, 27))

        api.post(lead, "/slots/$tuesdaySlot/deactivate").andExpect { status { isOk() } }

        val row = jdbc.queryForMap("SELECT fixed_slot_id, withdrawal_effective_date FROM student WHERE user_id = ?", student)
        assertThat(row["fixed_slot_id"]).isNull()
        assertThat(row["withdrawal_effective_date"]).isNull()
        assertThat(jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, student)).isFalse()
        val audit = jdbc.queryForMap(
            "SELECT user_id, closed_span_start, closed_span_end FROM student_audit WHERE student_id = ? AND event = 'WITHDRAWAL'", student,
        )
        assertThat(audit["user_id"]).isEqualTo(lead.userId)
        assertThat(audit["closed_span_start"].toString()).isEqualTo("2026-10-01")
        assertThat(audit["closed_span_end"].toString()).isEqualTo("2026-11-18")
        assertThat(cancellationReason(fixed)).isEqualTo("SLOT_DEACTIVATED")
        assertThat(cancellationReason(makeupBooking)).isEqualTo("WITHDRAWAL")
        assertThat(jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", request))
            .containsEntry("status", "CANCELLED").containsEntry("close_reason", "WITHDRAWAL")
    }

    @Test
    fun `D26_DI191_slotDeactivationKeepsUnscheduledStudentMonthly`() {
        val student = fixtures.monthlyStudent(tuesdaySlot, startDate = LocalDate.of(2026, 10, 1))

        api.post(lead, "/slots/$tuesdaySlot/deactivate").andExpect { status { isOk() } }

        assertThat(jdbc.queryForObject("SELECT active FROM app_user WHERE id = ?", Boolean::class.java, student)).isTrue()
        assertThat(jdbc.queryForObject("SELECT fixed_slot_id FROM student WHERE user_id = ?", Long::class.javaObjectType, student)).isNull()
        assertThat(jdbc.queryForObject("SELECT enrollment_type FROM student WHERE user_id = ?", String::class.java, student)).isEqualTo("MONTHLY")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM student_audit WHERE student_id = ? AND event = 'WITHDRAWAL'", Int::class.java, student)).isZero()
    }

    private fun cancellationReason(booking: Long): String? =
        jdbc.queryForObject("SELECT cancellation_reason FROM booking WHERE id = ?", String::class.java, booking)

    @Test
    fun `RN18_DI187_makeupTargetAfterPaidMonthRejected`() {
        val student = scheduledStudent()
        val original = absence(student)
        val session = api.studentSession(student)

        api.post(session, "/students/me/makeup-requests", makeupBody(original, LocalDate.of(2026, 12, 4)))
            .isError(409, "invalid_target")
            .andExpect { jsonPath("$.error.message") { value("Esa clase es posterior a la fecha de baja.") } }
        api.post(session, "/students/me/makeup-requests", makeupBody(original, LocalDate.of(2026, 11, 27))).andExpect { status { isCreated() } }
    }

    @Test
    fun `RN18_DI187_counterProposalAfterPaidMonthRejected`() {
        val student = scheduledStudent()
        val request = fixtures.makeupRequest(student, absence(student), fridaySlot, targetDate = LocalDate.of(2026, 11, 27))

        api.post(lead, "/makeup-requests/$request/counter-propose", mapOf("proposedSlotId" to fridaySlot, "proposedDate" to "2026-12-04"))
            .isError(409, "invalid_target")
        api.post(lead, "/makeup-requests/$request/counter-propose", mapOf("proposedSlotId" to fridaySlot, "proposedDate" to "2026-11-27"))
            .andExpect { status { isOk() } }
    }

    @Test
    fun `RN18_DI187_acceptingACounterProposalAfterPaidMonthCancelsTheRequest`() {
        val student = scheduledStudent()
        val now = OffsetDateTime.parse("2026-11-19T15:00:00Z")
        val request = fixtures.makeupRequest(
            student, absence(student), fridaySlot, status = "COUNTER_PROPOSED", targetDate = LocalDate.of(2026, 11, 27),
            proposedSlotId = fridaySlot, proposedDate = LocalDate.of(2026, 12, 4), expiresAt = now.plusHours(24), createdAt = now,
        )

        api.post(api.studentSession(student), "/students/me/makeup-requests/$request/accept").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.closeReason") { value("TARGET_UNAVAILABLE") }
        }
    }

    @Test
    fun `DI187_makeupOptionsEndBeforeEffectiveDate`() {
        val student = scheduledStudent()
        val original = absence(student)

        val studentOptions = api.jsonOf(
            api.get(api.studentSession(student), "/students/me/makeup-targets?originalBookingId=$original").andExpect { status { isOk() } },
        )
        // The student's own open request is what the teacher's list is about, so it exists only from here.
        val request = fixtures.makeupRequest(student, original, fridaySlot, targetDate = LocalDate.of(2026, 11, 27))
        val leadOptions = api.jsonOf(api.get(lead, "/makeup-requests/$request/target-options").andExpect { status { isOk() } })

        assertThat(lessonDates(studentOptions)).isNotEmpty().allMatch { it < effectiveDate }
        assertThat(lessonDates(leadOptions)).isNotEmpty().allMatch { it < effectiveDate }
    }

    private fun lessonDates(options: JsonNode): List<LocalDate> =
        (options["lessons"] as Iterable<JsonNode>).map { LocalDate.parse(it["lessonDate"].asString()) }

    @Test
    fun `RF20_DI187_myWithdrawalRequestsShowsEffectiveDateAndCannotRequest`() {
        val student = scheduledStudent(tuesdaySlot)
        val session = api.studentSession(student)

        api.get(session, "/students/me/withdrawal-requests").andExpect {
            status { isOk() }
            jsonPath("$.canRequest") { value(false) }
            jsonPath("$.withdrawalEffectiveDate") { value("2026-12-01") }
        }
        api.post(session, "/students/me/withdrawal-requests").isError(409, "withdrawal_scheduled")
    }

    private fun scheduleThroughTheWithdrawal(student: Long) {
        api.post(lead, "/students/$student/withdraw").andExpect { status { isOk() } }
    }

    private fun scheduledBookingDates(student: Long): List<LocalDate> = jdbc.queryForList(
        "SELECT lesson_date FROM booking WHERE student_id = ? AND status = 'SCHEDULED' ORDER BY lesson_date", LocalDate::class.java, student,
    ).filterNotNull()

    @Test
    fun `DI187_cancelScheduleRestoresFixedBookingsOfNextMonth`() {
        val student = fixtures.monthlyStudent(tuesdaySlot, startDate = LocalDate.of(2026, 10, 1))
        fixtures.monthlyFeePayment(student, october)
        fixtures.monthlyFeePayment(student, november)
        (0L..3L).forEach { fixtures.booking(student, tuesdaySlot, date = LocalDate.of(2026, 11, 24).plusWeeks(it)) }
        scheduleThroughTheWithdrawal(student)
        assertThat(scheduledBookingDates(student)).containsExactly(LocalDate.of(2026, 11, 24))

        api.post(lead, "/students/$student/scheduled-withdrawal/cancel").andExpect {
            status { isOk() }
            jsonPath("$.active") { value(true) }
            jsonPath("$.withdrawalEffectiveDate") { doesNotExist() }
            jsonPath("$.fixedSlot.id") { value(tuesdaySlot) }
        }

        val dates = scheduledBookingDates(student)
        assertThat(dates.containsAll(listOf(LocalDate.of(2026, 11, 24), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 15)))).isTrue()
        assertThat(dates.any { it >= LocalDate.of(2027, 1, 1) }).describedAs("the window is generated again").isTrue()
        assertThat(jdbc.queryForObject("SELECT withdrawal_effective_date FROM student WHERE user_id = ?", LocalDate::class.java, student)).isNull()
        val events = jdbc.queryForList("SELECT event FROM student_audit WHERE student_id = ? ORDER BY id", String::class.java, student)
        assertThat(events).containsExactly("WITHDRAWAL_SCHEDULED", "WITHDRAWAL_SCHEDULE_CANCELLED")
    }

    @Test
    fun `DI187_RN21_cancelScheduleOnOrAfterEffectiveDateIs409`() {
        val student = scheduledStudent(tuesdaySlot)
        jdbc.update("UPDATE student SET withdrawal_effective_date = ? WHERE user_id = ?", LocalDate.of(2026, 11, 1), student)

        api.post(lead, "/students/$student/scheduled-withdrawal/cancel").isError(409, "status_conflict")

        assertThat(jdbc.queryForObject("SELECT withdrawal_effective_date FROM student WHERE user_id = ?", LocalDate::class.java, student)).isNotNull()
        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM student_audit WHERE student_id = ? AND event = 'WITHDRAWAL_SCHEDULE_CANCELLED'", Int::class.java, student,
            ),
        ).isZero()
    }

    @Test
    fun `DI187_cancelScheduleWithoutScheduleIs409`() {
        val student = fixtures.monthlyStudent(tuesdaySlot)

        api.post(lead, "/students/$student/scheduled-withdrawal/cancel").isError(409, "status_conflict")
            .andExpect { jsonPath("$.error.message") { value("El alumno no tiene una baja programada.") } }
        api.post(lead, "/students/-1/scheduled-withdrawal/cancel").isError(404, "not_found")
    }

    @Test
    fun `DI187_cancelScheduleIsLeadTeacherOnly`() {
        val student = scheduledStudent(tuesdaySlot)

        api.post(api.assistant(), "/students/$student/scheduled-withdrawal/cancel").andExpect { status { isForbidden() } }
        api.post(api.studentSession(student), "/students/$student/scheduled-withdrawal/cancel").andExpect { status { isForbidden() } }
    }
}
