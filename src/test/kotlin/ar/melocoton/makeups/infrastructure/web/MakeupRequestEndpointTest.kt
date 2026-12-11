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
import java.time.YearMonth

/**
 * Requesting a make-up and cancelling the request, end to end (CU-07; RF-14, RF-15, RF-47; DI-144, DI-146, DI-151).
 * The clock is fixed at Thursday 2026-11-19, 12:00 in Buenos Aires; the horizon ends on 2027-01-18. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class MakeupRequestEndpointTest(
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

    private fun slotOn(dayOfWeek: Int, active: Boolean = true): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time, active) VALUES (?, '18:00', '20:00', ?) RETURNING id",
        Long::class.java, dayOfWeek, active,
    )!!

    /** A monthly student since October with the given months paid. */
    private fun student(vararg paid: YearMonth): Long =
        api.monthlyStudent(start = LocalDate.of(2026, 10, 1)).also { id -> paid.forEach { fixtures.monthlyFeePayment(id, it) } }

    private fun absence(studentId: Long, date: LocalDate = LocalDate.of(2026, 10, 29)): Long =
        fixtures.booking(studentId, absenceSlot, status = "ABSENT_RECOVERABLE", date = date)

    private fun requestBody(original: Long, slot: Long = fridaySlot, date: LocalDate = friday) =
        mapOf("originalBookingId" to original, "targetSlotId" to slot, "targetDate" to date.toString())

    private fun requestCount() = jdbc.queryForObject("SELECT count(*) FROM makeup_request", Int::class.java)!!

    private val october = YearMonth.of(2026, 10)
    private val november = YearMonth.of(2026, 11)

    @Test
    fun `RN18_makeupRequestToClosedLessonIsRejected`() {
        val studentId = student(october, november)
        val original = absence(studentId)
        fixtures.lessonClosure(fridaySlot, friday)
        val before = requestCount()

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(original)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("invalid_target") }
        }

        assertThat(requestCount()).isEqualTo(before)
    }

    @Test
    fun `CP03_requestingAValidMakeupCreatesAPendingRequest`() {
        val studentId = student(october, november)
        val original = absence(studentId)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(original)).andExpect {
            status { isCreated() }
            jsonPath("$.status") { value("PENDING") }
            jsonPath("$.studentId") { value(studentId) }
            jsonPath("$.original.bookingId") { value(original) }
            jsonPath("$.original.lessonDate") { value("2026-10-29") }
            jsonPath("$.target.slotId") { value(fridaySlot) }
            jsonPath("$.target.lessonDate") { value("2026-11-20") }
            jsonPath("$.target.startTime") { value("18:00") }
        }

        val stored = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, original)
        assertThat(stored).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `CP04_inArrearsIsRejectedAndNothingIsCreated`() {
        val studentId = student(november)
        val original = absence(studentId)
        val before = requestCount()

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(original)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("in_arrears") }
            jsonPath("$.error.details.owedMonths[0]") { value("2026-10") }
        }

        assertThat(requestCount()).isEqualTo(before)
    }

    @Test
    fun `RF15_secondRequestWithAnOpenOneIs409`() {
        val studentId = student(october, november)
        val first = absence(studentId, LocalDate.of(2026, 10, 22))
        val second = absence(studentId)
        fixtures.makeupRequest(studentId, first, fridaySlot)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(second)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("open_request_exists") }
        }
    }

    @Test
    fun `RF15_entitlementReservedIs409`() {
        val studentId = student(october, november)
        val reservedFor = absence(studentId, LocalDate.of(2026, 10, 22))
        val original = absence(studentId)
        fixtures.booking(studentId, fridaySlot, type = "MAKEUP", originalBookingId = reservedFor, date = LocalDate.of(2026, 11, 27))

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(original)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("entitlement_used") }
        }
    }

    @Test
    fun `DI151_anExpiredOpenRequestDoesNotBlockANewOne`() {
        val studentId = student(october, november)
        val first = absence(studentId, LocalDate.of(2026, 10, 22))
        val second = absence(studentId)
        val expired = fixtures.makeupRequest(studentId, first, fridaySlot, targetDate = LocalDate.of(2026, 11, 12))

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(second)).andExpect {
            status { isCreated() }
        }

        val row = jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", expired)
        assertThat(row["status"]).isEqualTo("CANCELLED")
        assertThat(row["close_reason"]).isEqualTo("EXPIRED")
    }

    @Test
    fun `RF14_teacherRequestsOnBehalfOfTheStudent`() {
        val studentId = student(october, november)
        val original = absence(studentId)
        val lead = api.lead()

        api.post(lead, "/students/$studentId/makeup-requests", requestBody(original)).andExpect {
            status { isCreated() }
            jsonPath("$.studentId") { value(studentId) }
        }

        val createdBy = jdbc.queryForObject("SELECT created_by FROM makeup_request WHERE student_id = ?", Long::class.java, studentId)
        assertThat(createdBy).isEqualTo(lead.userId)
    }

    @Test
    fun `RF14_capacityFullTargetIs409`() {
        val studentId = student(october, november)
        val original = absence(studentId)
        repeat(12) { fixtures.booking(student(), fridaySlot, date = friday) }

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(original)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("capacity_full") }
        }
    }

    @Test
    fun `DI146_aTargetAfterDay60Is409`() {
        val studentId = student(october, november)
        val original = absence(studentId)

        api.post(
            api.studentSession(studentId), "/students/me/makeup-requests",
            requestBody(original, date = LocalDate.of(2027, 1, 22)),
        ).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("invalid_target") }
        }
    }

    @Test
    fun `RF14_targetsListOnlyValidLessons`() {
        val studentId = student(october, november)
        val original = absence(studentId)
        val busyFriday = LocalDate.of(2026, 11, 27)
        val fullFriday = LocalDate.of(2026, 12, 4)
        fixtures.booking(studentId, absenceSlot, date = busyFriday)
        repeat(12) { fixtures.booking(student(), fridaySlot, date = fullFriday) }
        val inactiveSlot = slotOn(dayOfWeek = 6, active = false)

        val response = api.jsonOf(
            api.get(api.studentSession(studentId), "/students/me/makeup-targets?originalBookingId=$original")
                .andExpect { status { isOk() } },
        )

        assertThat(response["horizonEnd"].asString()).isEqualTo("2027-01-18")
        val fridayDates = response["lessons"].filter { it["slotId"].asLong() == fridaySlot }.map { it["lessonDate"].asString() }
        assertThat(fridayDates).contains("2026-11-20", "2026-12-11").doesNotContain("2026-11-27", "2026-12-04", "2027-01-22")
        assertThat(response["lessons"].filter { it["slotId"].asLong() == fridaySlot }.first()["freeSpots"].asInt()).isEqualTo(12)
        assertThat(response["lessons"].none { it["slotId"].asLong() == inactiveSlot }).isTrue()
    }

    @Test
    fun `RF47_cancellingAPendingRequestKeepsTheEntitlementAvailable`() {
        val studentId = student(october, november)
        val original = absence(studentId)
        val session = api.studentSession(studentId)
        val created = api.jsonOf(api.post(session, "/students/me/makeup-requests", requestBody(original)))

        api.post(session, "/students/me/makeup-requests/${created["id"].asLong()}/cancel").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.closeReason") { value("CANCELLATION") }
        }

        api.get(session, "/students/me/makeup-candidates").andExpect {
            status { isOk() }
            jsonPath("$[0].bookingId") { value(original) }
            jsonPath("$[0].entitlementStatus") { value("AVAILABLE") }
        }
    }

    @Test
    fun `RF47_theTeacherCancelsAPendingRequest`() {
        val studentId = student(october, november)
        val request = fixtures.makeupRequest(studentId, absence(studentId), fridaySlot)

        api.post(api.lead(), "/makeup-requests/$request/cancel").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("CANCELLED") }
        }
    }

    @Test
    fun `DI144_cancellingAnotherStudentsRequestIs403`() {
        val owner = student(october, november)
        val request = fixtures.makeupRequest(owner, absence(owner), fridaySlot)
        val other = student(october, november)

        api.post(api.studentSession(other), "/students/me/makeup-requests/$request/cancel").andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("request_not_owned") }
        }
    }

    @Test
    fun `CU07_1b_absenceOfTodayIsTooRecent`() {
        val studentId = student(october, november)
        val original = absence(studentId, LocalDate.of(2026, 11, 19))

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(original)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("absence_too_recent") }
        }
    }

    @Test
    fun `RF63_requestViewsMarkTheExceptionalOriginal`() {
        val studentId = student(october, november)
        val closed = fixtures.booking(
            studentId, absenceSlot, status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = LocalDate.of(2026, 10, 29),
        )
        val request = fixtures.makeupRequest(studentId, closed, fridaySlot, status = "CANCELLED")
        val session = api.studentSession(studentId)

        val own = api.jsonOf(api.get(session, "/students/me/makeup-requests").andExpect { status { isOk() } })
        assertThat(own.first { it["id"].asLong() == request }["original"]["kind"].asString()).isEqualTo("EXCEPTIONAL")
        api.get(api.lead(), "/makeup-requests/$request").andExpect {
            status { isOk() }
            jsonPath("$.request.original.kind") { value("EXCEPTIONAL") }
        }

        val absenceStudent = student(october, november)
        val absence = absence(absenceStudent)
        val absenceRequest = fixtures.makeupRequest(absenceStudent, absence, fridaySlot)
        api.get(api.lead(), "/makeup-requests/$absenceRequest").andExpect {
            jsonPath("$.request.original.kind") { value("ABSENCE") }
        }
    }

    @Test
    fun `RF14_aDropInStudentGetsEnrollmentTypeMismatch`() {
        val dropIn = api.dropInStudent()

        api.post(api.studentSession(dropIn), "/students/me/makeup-requests", requestBody(original = 1)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("enrollment_type_mismatch") }
        }
    }
}
