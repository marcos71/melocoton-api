package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.payments.infrastructure.web.PaymentApi
import jakarta.persistence.EntityManager
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.YearMonth

/**
 * The exceptional make-up of a lesson the workshop closed (RF-63, RN-17, D-36, DI-141, DI-202, DI-215, DI-216), end to
 * end. Every lesson is closed through the endpoint. The clock is fixed at Thursday 2026-11-19, 12:00 in Buenos Aires,
 * so the closure happens that day. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class ExceptionalMakeupEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
    @Autowired private val entityManager: EntityManager,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures

    /** Tuesday 18:00, the slot of the closed lesson. */
    private val closedSlot = fixtures.slot()
    private val closedDate = LocalDate.of(2026, 11, 24)
    private val fridaySlot = slotOn(dayOfWeek = 5)
    private val friday = LocalDate.of(2026, 11, 20)
    private val november = YearMonth.of(2026, 11)

    private fun slotOn(dayOfWeek: Int, start: String = "18:00", end: String = "20:00"): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time, active) VALUES (?, ?::time, ?::time, true) RETURNING id",
        Long::class.java, dayOfWeek, start, end,
    )!!

    private fun student(): Long = api.monthlyStudent().also {
        fixtures.monthlyFeePayment(it, YearMonth.of(2026, 10))
        fixtures.monthlyFeePayment(it, november)
    }

    private fun close(slot: Long, date: LocalDate) =
        api.post(api.lead(), "/slots/$slot/lessons/$date/close", mapOf("reason" to "Corte de luz")).andExpect { status { isOk() } }

    /** The student's fixed booking of the closed lesson, cancelled by the closure; closes the lesson once. */
    private fun closedBookingOf(studentId: Long): Long {
        val booking = fixtures.booking(studentId, closedSlot, date = closedDate)
        close(closedSlot, closedDate)
        return booking
    }

    private fun absence(studentId: Long, date: LocalDate = LocalDate.of(2026, 11, 3)): Long =
        fixtures.booking(studentId, closedSlot, status = "ABSENT_RECOVERABLE", date = date)

    private fun makeup(studentId: Long, original: Long, slot: Long, date: LocalDate, status: String = "SCHEDULED") =
        fixtures.booking(studentId, slot, type = "MAKEUP", status = status, originalBookingId = original, date = date)

    private fun requestBody(original: Long) =
        mapOf("originalBookingId" to original, "targetSlotId" to fridaySlot, "targetDate" to friday.toString())

    private fun candidates(studentId: Long): JsonNode =
        api.jsonOf(api.get(api.studentSession(studentId), "/students/me/makeup-candidates").andExpect { status { isOk() } })

    private fun exceptionalCandidate(studentId: Long): JsonNode? =
        candidates(studentId).firstOrNull { it["kind"].asString() == "EXCEPTIONAL" }

    private fun entitlements(studentId: Long): String =
        api.get(api.studentSession(studentId), "/students/me/makeup-entitlements").andReturn().response.contentAsString

    private fun calendarEntry(studentId: Long, booking: Long, month: String = "2026-11"): JsonNode =
        api.jsonOf(api.get(api.studentSession(studentId), "/students/me/calendar?month=$month").andExpect { status { isOk() } })["bookings"]
            .first { it["id"].asLong() == booking }

    private fun statusOf(bookingId: Long) = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, bookingId)

    private fun requestCount() = jdbc.queryForObject("SELECT count(*) FROM makeup_request", Int::class.java)!!

    @Test
    fun `CP14_closedLessonGivesTheFixedStudentsAnExceptionalMakeupAndNotTheDropIn`() {
        val first = student()
        val second = student()
        val dropIn = api.dropInStudent()
        fixtures.booking(first, closedSlot, date = closedDate)
        fixtures.booking(second, closedSlot, date = closedDate)
        fixtures.booking(dropIn, closedSlot, type = "DROP_IN", date = closedDate)

        close(closedSlot, closedDate)

        for (studentId in listOf(first, second)) {
            val candidates = candidates(studentId)
            assertThat(candidates.size()).isEqualTo(1)
            assertThat(candidates[0]["kind"].asString()).isEqualTo("EXCEPTIONAL")
            assertThat(candidates[0]["lessonDate"].asString()).isEqualTo("2026-11-24")
            assertThat(candidates[0]["requestableFrom"].asString()).isEqualTo("2026-11-19")
            assertThat(candidates[0]["requestDeadline"].asString()).isEqualTo("2027-02-24")
            assertThat(candidates[0]["entitlementStatus"].asString()).isEqualTo("AVAILABLE")
            assertThat(candidates[0]["entitlementMonth"]?.isNull ?: true).isTrue()
        }
        assertThat(candidates(dropIn).size()).isZero()
    }

    @Test
    fun `RF63_requestsTheExceptionalAfterUsingTheMonthEntitlement`() {
        val studentId = student()
        val used = absence(studentId)
        makeup(studentId, used, fridaySlot, LocalDate.of(2026, 11, 12), status = "PRESENT")
        val closed = closedBookingOf(studentId)

        val created = api.jsonOf(
            api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(closed)).andExpect {
                status { isCreated() }
                jsonPath("$.original.kind") { value("EXCEPTIONAL") }
            },
        )

        api.post(api.lead(), "/makeup-requests/${created["id"].asLong()}/approve").andExpect { status { isOk() } }
        assertThat(exceptionalCandidate(studentId)!!["entitlementStatus"].asString()).isEqualTo("RESERVED")
    }

    @Test
    fun `RF63_exceptionalRequiresBeingUpToDate`() {
        val studentId = api.monthlyStudent().also { fixtures.monthlyFeePayment(it, november) }
        val closed = closedBookingOf(studentId)
        val before = requestCount()

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(closed)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("in_arrears") }
        }

        assertThat(requestCount()).isEqualTo(before)
    }

    @Test
    fun `RF63_exceptionalExpiresAfterTheMaxAge`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        // The closure endpoint only closes lessons ahead, so the lesson moves back to a Tuesday whose 3-month deadline has passed.
        val longAgo = LocalDate.of(2026, 7, 14)
        jdbc.update("UPDATE booking SET lesson_date = ? WHERE id = ?", longAgo, closed)
        jdbc.update("UPDATE lesson_closure SET lesson_date = ? WHERE slot_id = ?", longAgo, closedSlot)
        entityManager.clear() // the closure request loaded the booking, and the update above went around JPA

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(closed)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("absence_expired") }
        }

        assertThat(exceptionalCandidate(studentId)).isNull()
        val entry = calendarEntry(studentId, closed, month = "2026-07")
        assertThat(entry["status"].asString()).isEqualTo("CANCELLED")
        assertThat(entry["requestDeadline"]?.isNull ?: true).isTrue()
    }

    @Test
    fun `RF63_exceptionalSharesTheOpenRequestRule`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        fixtures.makeupRequest(studentId, absence(studentId, LocalDate.of(2026, 10, 29)), fridaySlot)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(closed)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("open_request_exists") }
        }
    }

    @Test
    fun `RF63_dropInStudentCannotRequestIt`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        jdbc.update("UPDATE student SET enrollment_type = 'DROP_IN', fixed_slot_id = NULL, monthly_start_date = NULL WHERE user_id = ?", studentId)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests", requestBody(closed)).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("enrollment_type_mismatch") }
        }
    }

    @Test
    fun `RF63_teacherRequestsTheExceptionalOnBehalfOfTheStudent`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        val lead = api.lead()

        api.get(lead, "/students/$studentId/makeup-candidates").andExpect {
            status { isOk() }
            jsonPath("$[0].kind") { value("EXCEPTIONAL") }
        }
        api.post(lead, "/students/$studentId/makeup-requests", requestBody(closed)).andExpect {
            status { isCreated() }
            jsonPath("$.studentId") { value(studentId) }
        }
    }

    @Test
    fun `TT40_presentInTheExceptionalMakeupMakesTheClosedBookingMadeUp`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        val morning = slotOn(dayOfWeek = 4, start = "11:00", end = "12:00")
        val makeup = makeup(studentId, closed, morning, FixedClockTestConfig.TODAY)
        val before = entitlements(studentId)

        api.post(api.lead(), "/bookings/$makeup/record-attendance", mapOf("status" to "PRESENT")).andExpect { status { isOk() } }

        assertThat(statusOf(closed)).isEqualTo("MADE_UP")
        assertThat(calendarEntry(studentId, closed)["status"].asString()).isEqualTo("MADE_UP")
        assertThat(exceptionalCandidate(studentId)).isNull()
        assertThat(entitlements(studentId)).isEqualTo(before)
    }

    @Test
    fun `RF63_absentInTheExceptionalConsumesItAndLeavesTheMonthAlone`() {
        val studentId = student()
        val sameMonthAbsence = absence(studentId)
        val closed = closedBookingOf(studentId)
        val morning = slotOn(dayOfWeek = 4, start = "11:00", end = "12:00")
        val makeup = makeup(studentId, closed, morning, FixedClockTestConfig.TODAY)
        val before = entitlements(studentId)

        api.post(api.lead(), "/bookings/$makeup/record-attendance", mapOf("status" to "ABSENT")).andExpect { status { isOk() } }

        assertThat(statusOf(closed)).isEqualTo("CANCELLED")
        assertThat(exceptionalCandidate(studentId)).isNull()
        assertThat(entitlements(studentId)).isEqualTo(before)
        val remaining = candidates(studentId)
        assertThat(remaining.size()).isEqualTo(1)
        assertThat(remaining[0]["bookingId"].asLong()).isEqualTo(sameMonthAbsence)
        assertThat(statusOf(sameMonthAbsence)).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `RF63_lateCancelConsumesTheExceptional`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        val makeup = makeup(studentId, closed, slotOn(dayOfWeek = 5, start = "11:59"), friday)

        api.post(
            api.studentSession(studentId), "/students/me/bookings/$makeup/cancel", mapOf("acceptLateCancellation" to true),
        ).andExpect { status { isOk() } }

        assertThat(exceptionalCandidate(studentId)).isNull()
        assertThat(statusOf(closed)).isEqualTo("CANCELLED")
    }

    @Test
    fun `RF63_cancelWith24HoursReturnsTheExceptional`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        val makeup = makeup(studentId, closed, slotOn(dayOfWeek = 5, start = "12:00"), friday)
        assertThat(exceptionalCandidate(studentId)!!["entitlementStatus"].asString()).isEqualTo("RESERVED")

        api.post(api.studentSession(studentId), "/students/me/bookings/$makeup/cancel").andExpect { status { isOk() } }

        assertThat(exceptionalCandidate(studentId)!!["entitlementStatus"].asString()).isEqualTo("AVAILABLE")
    }

    @Test
    fun `RF63_closingTheTargetLessonReturnsTheExceptional`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        val targetDate = LocalDate.of(2026, 11, 27)
        makeup(studentId, closed, fridaySlot, targetDate)
        assertThat(exceptionalCandidate(studentId)!!["entitlementStatus"].asString()).isEqualTo("RESERVED")

        close(fridaySlot, targetDate)

        assertThat(exceptionalCandidate(studentId)!!["entitlementStatus"].asString()).isEqualTo("AVAILABLE")
    }

    @Test
    fun `RF13_calendarShowsTheDeadlineOfAnAvailableExceptional`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)

        val entry = calendarEntry(studentId, closed)

        assertThat(entry["status"].asString()).isEqualTo("CANCELLED")
        assertThat(entry["cancellationReason"].asString()).isEqualTo("WORKSHOP_CLOSURE")
        assertThat(entry["requestDeadline"].asString()).isEqualTo("2027-02-24")
    }

    @Test
    fun `DI243_calendarTellsTheKindOfEachMakeup`() {
        val studentId = student()
        val absence = absence(studentId)
        val absenceMakeup = makeup(studentId, absence, fridaySlot, friday)
        val closed = closedBookingOf(studentId)
        val exceptionalMakeup = makeup(studentId, closed, fridaySlot, LocalDate.of(2026, 11, 27))

        assertThat(calendarEntry(studentId, absenceMakeup)["originalKind"].asString()).isEqualTo("ABSENCE")
        assertThat(calendarEntry(studentId, exceptionalMakeup)["originalKind"].asString()).isEqualTo("EXCEPTIONAL")
        assertThat(calendarEntry(studentId, absence)["originalKind"]?.isNull ?: true).isTrue()
        assertThat(calendarEntry(studentId, closed)["originalKind"]?.isNull ?: true).isTrue()
    }

    @Test
    fun `DI243_teacherCalendarOfAStudentTellsTheKind`() {
        val studentId = student()
        val closed = closedBookingOf(studentId)
        val exceptionalMakeup = makeup(studentId, closed, fridaySlot, LocalDate.of(2026, 11, 27))

        val entry = api.jsonOf(api.get(api.lead(), "/students/$studentId/calendar?month=2026-11").andExpect { status { isOk() } })["bookings"]
            .first { it["id"].asLong() == exceptionalMakeup }

        assertThat(entry["originalKind"].asString()).isEqualTo("EXCEPTIONAL")
    }
}
