package ar.melocoton.payments.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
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
 * Reading payments as the lead teacher, end to end against the test database (CU-17; RN-11, RN-12; DI-113,
 * DI-115, DI-120 to DI-122, DI-127; CP-22). The clock is fixed at 2026-11-19. Each test is rolled back, but
 * other tests may leave committed students behind, so lists are narrowed by student or checked by id.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class PaymentReadEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val lead = api.lead()

    private fun pay(student: Long, period: String, paidOn: String = "2026-11-19") {
        api.record(lead, api.monthlyFee(student, period, mapOf("paidOn" to paidOn))).andExpect { status { isCreated() } }
    }

    private fun ResultActionsDsl.items() = api.jsonOf(this)["items"].let { items -> (0 until items.size()).map { items[it] } }

    private fun ResultActionsDsl.isError(expected: Int, code: String) = andExpect {
        status { isEqualTo(expected) }
        jsonPath("$.error.code") { value(code) }
    }

    @Test
    fun `CU17_theLeadTeacherListsPaymentsByStudentPeriodAndConcept`() {
        val student = api.monthlyStudent()
        val dropIn = api.dropInStudent()
        val booking = api.fixtures.booking(dropIn, api.fixtures.slot(), type = "DROP_IN", date = LocalDate.of(2026, 12, 1))
        pay(student, "2026-10")
        pay(student, "2026-11")
        api.record(lead, api.dropInClass(dropIn, booking)).andExpect { status { isCreated() } }

        val byStudent = api.get(lead, "/payments?studentId=$student&period=2026-10").andExpect { status { isOk() } }.items()
        val byConcept = api.get(lead, "/payments?studentId=$dropIn&concept=DROP_IN_CLASS").items()
        val periodDropsDropIns = api.get(lead, "/payments?studentId=$dropIn&period=2026-11").items()

        assertThat(byStudent.map { it["period"].asString() }).containsExactly("2026-10")
        assertThat(byStudent.single()["student"]["id"].asLong()).isEqualTo(student)
        assertThat(byStudent.single()["recordedBy"]["id"].asLong()).isEqualTo(lead.userId)
        assertThat(byConcept.single()["lessonDate"].asString()).isEqualTo("2026-12-01")
        assertThat(periodDropsDropIns).isEmpty()
    }

    @Test
    fun `DI115_paymentsArePagedWithACursor`() {
        val student = api.monthlyStudent(start = LocalDate.of(2026, 9, 1))
        pay(student, "2026-09", paidOn = "2026-09-12")
        pay(student, "2026-10", paidOn = "2026-10-12")
        pay(student, "2026-11", paidOn = "2026-11-12")

        val first = api.get(lead, "/payments?studentId=$student&limit=2").andExpect { status { isOk() } }
        val cursor = api.jsonOf(first)["nextCursor"].asString()
        val second = api.get(lead, "/payments?studentId=$student&limit=2&cursor=$cursor")

        assertThat(first.items().map { it["period"].asString() }).containsExactly("2026-11", "2026-10")
        assertThat(second.items().map { it["period"].asString() }).containsExactly("2026-09")
        assertThat(api.jsonOf(second)["nextCursor"].isNull).isTrue()
    }

    @Test
    fun `DI115_aBadCursorIsAValidationError`() {
        api.get(lead, "/payments?cursor=not-a-cursor").isError(400, "validation_error")
        api.get(lead, "/payments?limit=0").isError(400, "validation_error")
        api.get(lead, "/payments?limit=101").isError(400, "validation_error")
        api.get(lead, "/payments?period=november").isError(400, "validation_error")
    }

    @Test
    fun `CU17_withoutPaymentsTheListIsEmpty`() {
        val student = api.monthlyStudent()

        assertThat(api.get(lead, "/payments?studentId=$student").items()).isEmpty()
        api.get(lead, "/students/$student/payments").andExpect {
            status { isOk() }
            jsonPath("$.payments.length()") { value(0) }
        }
    }

    @Test
    fun `CU17_standingsListTheStudentsInArrearsWithTheirOwedMonths`() {
        val lateStudent = api.monthlyStudent(start = LocalDate.of(2026, 9, 1))
        val paidStudent = api.monthlyStudent(start = LocalDate.of(2026, 11, 1))
        pay(paidStudent, "2026-11")

        val late = api.jsonOf(api.get(lead, "/payment-standings?studentId=$lateStudent").andExpect { status { isOk() } })
        val paid = api.jsonOf(api.get(lead, "/payment-standings?studentId=$paidStudent"))

        assertThat(late.size()).isEqualTo(1)
        assertThat(late[0]["standing"].asString()).isEqualTo("IN_ARREARS")
        assertThat(late[0]["owedMonths"].values().map { it.asString() }).containsExactly("2026-09", "2026-10", "2026-11")
        assertThat(paid[0]["standing"].asString()).isEqualTo("UP_TO_DATE")
        assertThat(paid[0]["owedMonths"].size()).isZero()
    }

    @Test
    fun `CU17_standingsFilterByStanding`() {
        val late = api.monthlyStudent(start = LocalDate.of(2026, 10, 1))
        val upToDate = api.monthlyStudent(start = LocalDate.of(2026, 11, 1))
        pay(upToDate, "2026-11")

        val arrears = api.jsonOf(api.get(lead, "/payment-standings?standing=IN_ARREARS"))
        val ok = api.jsonOf(api.get(lead, "/payment-standings?standing=UP_TO_DATE"))

        assertThat(arrears.values().map { it["student"]["id"].asLong() }).contains(late).doesNotContain(upToDate)
        assertThat(ok.values().map { it["student"]["id"].asLong() }).contains(upToDate).doesNotContain(late)
        assertThat(arrears.values().map { it["standing"].asString() }.toSet()).containsExactly("IN_ARREARS")
    }

    @Test
    fun `DI121_aDropInStudentHasNoStanding`() {
        val dropIn = api.dropInStudent()

        assertThat(api.jsonOf(api.get(lead, "/payment-standings?studentId=$dropIn")).size()).isZero()
        api.get(lead, "/students/$dropIn/payments").andExpect {
            status { isOk() }
            jsonPath("$.enrollmentType") { value("DROP_IN") }
            jsonPath("$.paymentStanding") { doesNotExist() }
            jsonPath("$.owedMonths.length()") { value(0) }
        }
    }

    @Test
    fun `DI122_anInactiveStudentShowsPaymentsButNoStanding`() {
        val student = api.monthlyStudent(start = LocalDate.of(2026, 9, 1))
        pay(student, "2026-09")
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", student)

        api.get(lead, "/students/$student/payments").andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { doesNotExist() }
            jsonPath("$.owedMonths.length()") { value(0) }
            jsonPath("$.payments.length()") { value(1) }
        }
        assertThat(api.jsonOf(api.get(lead, "/payment-standings?studentId=$student")).size()).isZero()
        assertThat(api.jsonOf(api.get(lead, "/payment-standings")).values().map { it["student"]["id"].asLong() }).doesNotContain(student)
        api.get(lead, "/students/$student/payable-items").andExpect {
            status { isOk() }
            jsonPath("$.periods.length()") { value(0) }
        }
    }

    @Test
    fun `CU17_aDropInStudentSeesEachBookingPrepaidOrNot`() {
        val dropIn = api.dropInStudent()
        val slot = api.fixtures.slot()
        val paid = api.fixtures.booking(dropIn, slot, type = "DROP_IN", date = LocalDate.of(2026, 12, 1))
        val unpaid = api.fixtures.booking(dropIn, slot, type = "DROP_IN", date = LocalDate.of(2026, 12, 8))
        api.fixtures.booking(dropIn, slot, type = "DROP_IN", status = "CANCELLED", cancellationReason = "STUDENT", date = LocalDate.of(2026, 12, 15))
        api.record(lead, api.dropInClass(dropIn, paid)).andExpect { status { isCreated() } }

        api.get(lead, "/students/$dropIn/payments").andExpect {
            status { isOk() }
            jsonPath("$.dropInBookings.length()") { value(2) }
            jsonPath("$.dropInBookings[0].id") { value(paid) }
            jsonPath("$.dropInBookings[0].prepaymentStatus") { value("PREPAID") }
            jsonPath("$.dropInBookings[0].startTime") { value("18:00") }
            jsonPath("$.dropInBookings[1].id") { value(unpaid) }
            jsonPath("$.dropInBookings[1].prepaymentStatus") { value("NOT_PREPAID") }
            jsonPath("$.payments[0].lessonDate") { value("2026-12-01") }
        }
    }

    @Test
    fun `DI113_payableItemsListOwedMonthsAndTheCurrentOneOldestFirst`() {
        val student = api.monthlyStudent(start = LocalDate.of(2026, 9, 1))
        pay(student, "2026-10")

        api.get(lead, "/students/$student/payable-items").andExpect {
            status { isOk() }
            jsonPath("$.enrollmentType") { value("MONTHLY") }
            jsonPath("$.periods.length()") { value(2) }
            jsonPath("$.periods[0].period") { value("2026-09") }
            jsonPath("$.periods[0].owed") { value(true) }
            jsonPath("$.periods[1].period") { value("2026-11") }
            jsonPath("$.periods[1].owed") { value(true) }
            jsonPath("$.dropInBookings.length()") { value(0) }
        }
    }

    @Test
    fun `DI127_payableItemsOfADropInStudentAreItsUncancelledBookings`() {
        val dropIn = api.dropInStudent()
        val slot = api.fixtures.slot()
        val booking = api.fixtures.booking(dropIn, slot, type = "DROP_IN")
        api.fixtures.booking(dropIn, slot, type = "DROP_IN", status = "CANCELLED", cancellationReason = "STUDENT", date = LocalDate.of(2026, 12, 8))

        api.get(lead, "/students/$dropIn/payable-items").andExpect {
            status { isOk() }
            jsonPath("$.enrollmentType") { value("DROP_IN") }
            jsonPath("$.periods.length()") { value(0) }
            jsonPath("$.dropInBookings.length()") { value(1) }
            jsonPath("$.dropInBookings[0].id") { value(booking) }
            jsonPath("$.dropInBookings[0].prepaymentStatus") { value("NOT_PREPAID") }
        }
    }

    @Test
    fun `CU16_payableItemsOfAnUnknownStudentIsNotFound`() {
        api.get(lead, "/students/${Long.MAX_VALUE}/payable-items").isError(404, "not_found")
        api.get(lead, "/students/${Long.MAX_VALUE}/payments").isError(404, "not_found")
    }

    @Test
    fun `CP22_studentACannotReadStudentBsPayments`() {
        val a = api.studentSession(api.monthlyStudent())
        val b = api.monthlyStudent()

        api.get(a, "/students/$b/payments").isError(403, "role_not_allowed")
        api.get(a, "/students/$b/payable-items").isError(403, "role_not_allowed")
    }

    @Test
    fun `CP22_theAssistantTeacherCannotReadAnyPaymentRoute`() {
        val assistant = api.assistant()
        val student = api.monthlyStudent()

        api.get(assistant, "/payment-standings").isError(403, "role_not_allowed")
        api.get(assistant, "/students/$student/payments").isError(403, "role_not_allowed")
        api.get(assistant, "/students/$student/payable-items").isError(403, "role_not_allowed")
        api.get(assistant, "/payments").isError(403, "role_not_allowed")
    }

    @Test
    fun `DI174_dropInWithDebtFromAPastSpanIsListed`() {
        val dropIn = api.dropInStudent()
        api.fixtures.closedSpan(dropIn, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 30), enrollmentChange = true)

        val listed = api.jsonOf(api.get(lead, "/payment-standings?studentId=$dropIn").andExpect { status { isOk() } })

        assertThat(listed.size()).isEqualTo(1)
        assertThat(listed[0]["standing"].asString()).isEqualTo("IN_ARREARS")
        assertThat(listed[0]["owedMonths"].values().map { it.asString() }).containsExactly("2026-08", "2026-09")
    }

    @Test
    fun `DI174_dropInWithoutSpansIsNotListed`() {
        val dropIn = api.dropInStudent()

        assertThat(api.jsonOf(api.get(lead, "/payment-standings?studentId=$dropIn")).size()).isZero()
        assertThat(api.jsonOf(api.get(lead, "/payment-standings")).values().map { it["student"]["id"].asLong() }).doesNotContain(dropIn)
    }

    @Test
    fun `DI122_aWithdrawnStudentShowsItsStandingFromItsClosedSpansButIsNotListed`() {
        val student = api.monthlyStudent(start = LocalDate.of(2026, 9, 1), active = false)
        api.fixtures.closedSpan(student, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30))

        api.get(lead, "/students/$student/payments").andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { value("IN_ARREARS") }
            jsonPath("$.owedMonths[0]") { value("2026-09") }
        }
        assertThat(api.jsonOf(api.get(lead, "/payment-standings?studentId=$student")).size()).isZero()
    }
}
