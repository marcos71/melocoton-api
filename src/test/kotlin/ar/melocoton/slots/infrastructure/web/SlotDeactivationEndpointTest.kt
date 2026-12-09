package ar.melocoton.slots.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.bookings.application.ExtendFixedBookingWindow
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
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate

/**
 * Deactivating a slot as the lead teacher (CU-03 E2, RF-06, D-26, DI-61, DI-65, DI-180). The clock is fixed at Thursday
 * 2026-11-19, 12:00 in Buenos Aires; the fixture slot is on Tuesdays at 18:00. Each test is rolled back: the two
 * transactions of the use case join the test's one.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class SlotDeactivationEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
    @Autowired private val extendFixedBookingWindow: ExtendFixedBookingWindow,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val lead = api.lead()
    private val tuesday = LocalDate.of(2026, 11, 24)

    private fun ResultActionsDsl.isError(expected: Int, code: String) = andExpect {
        status { isEqualTo(expected) }
        jsonPath("$.error.code") { value(code) }
    }

    private fun bookingRow(id: Long) = jdbc.queryForMap("SELECT status, cancellation_reason, late_cancellation FROM booking WHERE id = ?", id)

    private fun deactivate(slot: Long) = api.post(lead, "/slots/$slot/deactivate")

    private fun isActive(slot: Long) = jdbc.queryForObject("SELECT active FROM slot WHERE id = ?", Boolean::class.java, slot)

    private fun withdrawalRequest(student: Long, status: String = "PENDING", closeReason: String? = null): Long = jdbc.queryForObject(
        """INSERT INTO withdrawal_request (student_id, status, created_by, created_at, close_reason, resolved_by, resolved_at)
           VALUES (?, ?, ?, '2026-11-10T12:00:00Z', ?, ?, CASE WHEN ? = 'PENDING' THEN NULL ELSE '2026-11-12T12:00:00Z'::timestamptz END)
           RETURNING id""",
        Long::class.javaObjectType, student, status, student, closeReason, lead.userId.takeIf { status != "PENDING" }, status,
    )!!

    private fun withdrawalRow(id: Long) =
        jdbc.queryForMap("SELECT status, close_reason, resolved_by, resolved_at FROM withdrawal_request WHERE id = ?", id)

    @Test
    fun `DI191_impactCarriesTheScheduledWithdrawalDateOfFixedStudents`() {
        val slot = fixtures.slot()
        val scheduled = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val unscheduled = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        jdbc.update("UPDATE student SET withdrawal_effective_date = '2026-12-01' WHERE user_id = ?", scheduled)

        val impact = api.jsonOf(api.get(lead, "/slots/$slot/deactivation-impact").andExpect { status { isOk() } })

        val dates = (impact["fixedStudents"] as Iterable<JsonNode>).associate { it["id"].asLong() to it["withdrawalEffectiveDate"] }
        assertThat(dates.getValue(scheduled).asString()).isEqualTo("2026-12-01")
        assertThat(dates.getValue(unscheduled).isNull).isTrue()
    }

    @Test
    fun `DI194_impactFlagsFixedStudentsWithAPendingWithdrawalRequest`() {
        val slot = fixtures.slot()
        val pending = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val resolved = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val none = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        withdrawalRequest(pending)
        withdrawalRequest(resolved, status = "CANCELLED", closeReason = "CANCELLATION")

        val impact = api.jsonOf(api.get(lead, "/slots/$slot/deactivation-impact").andExpect { status { isOk() } })

        val flags = (impact["fixedStudents"] as Iterable<JsonNode>).associate { it["id"].asLong() to it["pendingWithdrawalRequest"].asBoolean() }
        assertThat(flags).containsExactlyInAnyOrderEntriesOf(mapOf(pending to true, resolved to false, none to false))
    }

    @Test
    fun `RF06_deactivationListsAndCancelsWithRefund`() {
        val slot = fixtures.slot()
        val fixedStudent = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val fixed = (0L..1L).map { fixtures.booking(fixedStudent, slot, date = tuesday.plusWeeks(it)) }
        val absence = fixtures.booking(fixedStudent, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 27))
        val otherSlot = fixtures.slot()
        val makeupStudent = fixtures.monthlyStudent(otherSlot, startDate = LocalDate.of(2026, 9, 1))
        val makeupAbsence = fixtures.booking(makeupStudent, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 27))
        val makeup = fixtures.booking(makeupStudent, slot, type = "MAKEUP", originalBookingId = makeupAbsence, date = LocalDate.of(2026, 12, 15))
        val approved = fixtures.makeupRequest(makeupStudent, makeupAbsence, slot, status = "APPROVED", makeupBookingId = makeup, targetDate = LocalDate.of(2026, 12, 15))
        val requester = fixtures.monthlyStudent(otherSlot, startDate = LocalDate.of(2026, 9, 1))
        val requesterAbsence = fixtures.booking(requester, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 3))
        val pending = fixtures.makeupRequest(requester, requesterAbsence, slot, targetDate = LocalDate.of(2026, 12, 8))

        api.get(lead, "/slots/$slot/deactivation-impact").andExpect {
            status { isOk() }
            jsonPath("$.fixedStudents.length()") { value(1) }
            jsonPath("$.fixedStudents[0].id") { value(fixedStudent) }
            jsonPath("$.fixedStudents[0].phone") { value("1100000000") }
            jsonPath("$.fixedBookings") { value(2) }
            jsonPath("$.makeupBookings.length()") { value(1) }
            jsonPath("$.openRequests.length()") { value(1) }
        }
        deactivate(slot).andExpect {
            status { isOk() }
            jsonPath("$.slot.active") { value(false) }
            jsonPath("$.releasedStudents") { value(1) }
            jsonPath("$.fixedBookings") { value(2) }
            jsonPath("$.makeupBookings") { value(1) }
            jsonPath("$.makeupRequests") { value(1) }
        }

        assertThat(isActive(slot)).isFalse()
        assertThat(jdbc.queryForObject("SELECT fixed_slot_id FROM student WHERE user_id = ?", Long::class.javaObjectType, fixedStudent)).isNull()
        assertThat(jdbc.queryForObject("SELECT enrollment_type FROM student WHERE user_id = ?", String::class.java, fixedStudent)).isEqualTo("MONTHLY")
        (fixed + makeup).forEach {
            assertThat(bookingRow(it)).containsEntry("status", "CANCELLED").containsEntry("cancellation_reason", "SLOT_DEACTIVATED").containsEntry("late_cancellation", false)
        }
        assertThat(bookingRow(makeupAbsence)).containsEntry("status", "ABSENT_RECOVERABLE")
        assertThat(bookingRow(absence)).containsEntry("status", "ABSENT_RECOVERABLE")
        assertThat(jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", approved))
            .containsEntry("status", "CANCELLED").containsEntry("close_reason", "BOOKING_CANCELLED")
        assertThat(jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", pending))
            .containsEntry("status", "CANCELLED").containsEntry("close_reason", "SLOT_DEACTIVATED")
    }

    @Test
    fun `DI190_deactivationClosesPendingWithdrawalOfReleasedStudent`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val request = withdrawalRequest(student)

        api.get(lead, "/slots/$slot/deactivation-impact").andExpect {
            status { isOk() }
            jsonPath("$.fixedStudents[0].pendingWithdrawalRequest") { value(true) }
        }
        deactivate(slot).andExpect {
            status { isOk() }
            jsonPath("$.closedWithdrawalRequests") { value(1) }
        }

        assertThat(withdrawalRow(request)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "SLOT_DEACTIVATED")
            .containsEntry("resolved_by", null)
        assertThat(withdrawalRow(request)["resolved_at"]).isNotNull()
    }

    @Test
    fun `DI190_deactivationLeavesOtherWithdrawalRequestsUntouched`() {
        val slot = fixtures.slot()
        val otherSlot = fixtures.slot()
        val released = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val resolved = withdrawalRequest(released, status = "CANCELLED", closeReason = "CANCELLATION")
        val elsewhere = fixtures.monthlyStudent(otherSlot, startDate = LocalDate.of(2026, 9, 1))
        val bookedHere = fixtures.booking(elsewhere, slot, type = "DROP_IN", date = tuesday)
        val pendingElsewhere = withdrawalRequest(elsewhere)
        val before = listOf(withdrawalRow(resolved), withdrawalRow(pendingElsewhere))

        deactivate(slot).andExpect {
            status { isOk() }
            jsonPath("$.closedWithdrawalRequests") { value(0) }
        }

        assertThat(bookingRow(bookedHere)).containsEntry("status", "CANCELLED")
        assertThat(listOf(withdrawalRow(resolved), withdrawalRow(pendingElsewhere))).isEqualTo(before)
    }

    @Test
    fun `DI190_repeatedCompletionIsIdempotent`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val request = withdrawalRequest(student)

        deactivate(slot).andExpect { status { isOk() } }
        val closed = withdrawalRow(request)
        deactivate(slot).isError(409, "status_conflict")

        assertThat(withdrawalRow(request)).isEqualTo(closed)
    }

    @Test
    fun `DI180_deactivationCancelsFutureDropInsAndKeepsThePayment`() {
        val slot = fixtures.slot()
        val student = api.dropInStudent()
        val booking = fixtures.booking(student, slot, type = "DROP_IN", date = tuesday)
        api.record(lead, api.dropInClass(student, booking)).andExpect { status { isCreated() } }

        api.get(lead, "/slots/$slot/deactivation-impact").andExpect {
            status { isOk() }
            jsonPath("$.dropInBookings.length()") { value(1) }
            jsonPath("$.dropInBookings[0].student.id") { value(student) }
            jsonPath("$.dropInBookings[0].lessonDate") { value("2026-11-24") }
        }
        deactivate(slot).andExpect {
            status { isOk() }
            jsonPath("$.dropInBookings") { value(1) }
        }

        assertThat(bookingRow(booking)).containsEntry("status", "CANCELLED").containsEntry("cancellation_reason", "SLOT_DEACTIVATED")
        assertThat(api.paymentCount(student)).isEqualTo(1)
    }

    @Test
    fun `RF06_pastBookingsAreUntouched`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val past = fixtures.booking(student, slot, status = "PRESENT", date = LocalDate.of(2026, 11, 17))
        val future = fixtures.booking(student, slot, date = tuesday)

        deactivate(slot).andExpect { status { isOk() } }

        assertThat(bookingRow(past)).containsEntry("status", "PRESENT")
        assertThat(bookingRow(future)).containsEntry("status", "CANCELLED")
    }

    @Test
    fun `DI61_completionAfterAFailedSecondTransaction`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        val booking = fixtures.booking(student, slot, date = tuesday)
        jdbc.update("UPDATE slot SET active = false WHERE id = ?", slot)

        deactivate(slot).andExpect {
            status { isOk() }
            jsonPath("$.releasedStudents") { value(1) }
            jsonPath("$.fixedBookings") { value(1) }
        }
        assertThat(bookingRow(booking)).containsEntry("status", "CANCELLED")

        deactivate(slot).isError(409, "status_conflict")
    }

    @Test
    fun `RF06_deactivatingAnUnknownSlotIsNotFound`() {
        deactivate(Long.MAX_VALUE).isError(404, "not_found")
    }

    @Test
    fun `RF64_extensionSkipsAnInactiveSlot`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot, startDate = LocalDate.of(2026, 9, 1))
        jdbc.update("UPDATE slot SET active = false WHERE id = ?", slot)

        extendFixedBookingWindow.extend()

        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE student_id = ?", Int::class.java, student)).isZero()
    }
}
