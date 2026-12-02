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
 * Recording payments, end to end against the test database (CU-16; RN-06, RN-11, RN-12; D-49; DI-112, DI-114;
 * CP-18, CP-22). The clock is fixed at 2026-11-19. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class PaymentEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)

    private fun ResultActionsDsl.isError(expected: Int, code: String) = andExpect {
        status { isEqualTo(expected) }
        jsonPath("$.error.code") { value(code) }
    }

    @Test
    fun `CP18_aFutureMonthIsRejectedAndARepeatedMonthAsksToConfirm`() {
        val lead = api.lead()
        val student = api.monthlyStudent()
        api.record(lead, api.monthlyFee(student, "2026-11")).andExpect {
            status { isCreated() }
            jsonPath("$.payment.period") { value("2026-11") }
            jsonPath("$.payment.recordedBy") { value(lead.userId) }
        }

        api.record(lead, api.monthlyFee(student, "2026-12")).isError(400, "future_period")
        val duplicate = api.record(lead, api.monthlyFee(student, "2026-11"))
        duplicate.isError(409, "possible_duplicate")
        duplicate.andExpect { jsonPath("$.error.details.existingPayment.amount") { value(45000) } }
        api.record(lead, api.monthlyFee(student, "2026-11", mapOf("confirmDuplicate" to true))).andExpect { status { isCreated() } }

        assertThat(api.paymentCount(student)).isEqualTo(2)
    }

    @Test
    fun `DI114_previewWarnsOfTheDuplicateWithTheSameDetailsAsThe409`() {
        val lead = api.lead()
        val student = api.monthlyStudent()
        api.record(lead, api.monthlyFee(student, "2026-11")).andExpect { status { isCreated() } }

        val preview = api.jsonOf(api.preview(lead, api.monthlyFee(student, "2026-11")).andExpect { status { isOk() } })
        val error = api.jsonOf(api.record(lead, api.monthlyFee(student, "2026-11")))

        assertThat(preview["warnings"].size()).isEqualTo(1)
        assertThat(preview["warnings"][0]["code"].asString()).isEqualTo("possible_duplicate")
        assertThat(preview["warnings"][0]["details"]).isEqualTo(error["error"]["details"])
        assertThat(preview["summary"]["studentName"].asString()).isEqualTo("Test")
        assertThat(api.paymentCount(student)).isEqualTo(1)
    }

    @Test
    fun `CU16_4a_previewOfAFreshMonthHasNoWarningsAndSavesNothing`() {
        val student = api.monthlyStudent()

        api.preview(api.lead(), api.monthlyFee(student, "2026-11")).andExpect {
            status { isOk() }
            jsonPath("$.warnings.length()") { value(0) }
            jsonPath("$.summary.period") { value("2026-11") }
        }
        assertThat(api.paymentCount(student)).isZero()
    }

    @Test
    fun `CU16_3b_aMissingAmountIsAValidationError`() {
        val student = api.monthlyStudent()

        api.record(api.lead(), api.monthlyFee(student, "2026-11", mapOf("amount" to null))).andExpect {
            status { isBadRequest() }
            jsonPath("$.error.code") { value("validation_error") }
            jsonPath("$.error.message") { value("El monto es obligatorio y tiene que ser mayor a cero.") }
        }
    }

    @Test
    fun `DI112_aPaymentForAnInactiveStudentIsRejected`() {
        val student = api.monthlyStudent(active = false)

        api.record(api.lead(), api.monthlyFee(student, "2026-11")).isError(409, "student_inactive")
        assertThat(api.paymentCount(student)).isZero()
    }

    @Test
    fun `CU16_anUnknownStudentIsNotFound`() {
        api.record(api.lead(), api.monthlyFee(Long.MAX_VALUE, "2026-11")).isError(404, "not_found")
    }

    @Test
    fun `RN12_recordingTheOwedMonthLeavesTheStudentUpToDate`() {
        val lead = api.lead()
        val student = api.monthlyStudent(start = LocalDate.of(2026, 10, 1))

        api.record(lead, api.monthlyFee(student, "2026-10")).andExpect {
            status { isCreated() }
            jsonPath("$.paymentStanding") { value("IN_ARREARS") }
            jsonPath("$.owedMonths[0]") { value("2026-11") }
            jsonPath("$.prepaymentStatus") { doesNotExist() }
        }
        api.record(lead, api.monthlyFee(student, "2026-11")).andExpect {
            status { isCreated() }
            jsonPath("$.paymentStanding") { value("UP_TO_DATE") }
            jsonPath("$.owedMonths.length()") { value(0) }
        }
    }

    @Test
    fun `CU16_aDropInPaymentForTheBookingIsPrepaidAndASecondOneAsksToConfirm`() {
        val lead = api.lead()
        val student = api.dropInStudent()
        val booking = api.fixtures.booking(student, api.fixtures.slot(), type = "DROP_IN")

        api.record(lead, api.dropInClass(student, booking)).andExpect {
            status { isCreated() }
            jsonPath("$.prepaymentStatus") { value("PREPAID") }
            jsonPath("$.paymentStanding") { doesNotExist() }
            jsonPath("$.payment.bookingId") { value(booking) }
        }
        api.record(lead, api.dropInClass(student, booking)).isError(409, "possible_duplicate")
        api.record(lead, api.dropInClass(student, booking, mapOf("confirmDuplicate" to true))).andExpect { status { isCreated() } }
    }

    @Test
    fun `DI118_aCancelledOrForeignBookingIsNotPayable`() {
        val lead = api.lead()
        val student = api.dropInStudent()
        val other = api.dropInStudent()
        val slot = api.fixtures.slot()
        val cancelled = api.fixtures.booking(student, slot, type = "DROP_IN", status = "CANCELLED", cancellationReason = "STUDENT")
        val foreign = api.fixtures.booking(other, slot, type = "DROP_IN")

        api.record(lead, api.dropInClass(student, cancelled)).isError(400, "booking_not_payable")
        api.record(lead, api.dropInClass(student, foreign)).isError(400, "booking_not_payable")
    }

    @Test
    fun `RN06_D49_aMonthBeforeTheStartIsNotPayable`() {
        val student = api.monthlyStudent(start = LocalDate.of(2026, 11, 1))
        val dropIn = api.dropInStudent()

        api.record(api.lead(), api.monthlyFee(student, "2026-10")).isError(400, "period_not_payable")
        api.record(api.lead(), api.monthlyFee(dropIn, "2026-11")).isError(400, "period_not_payable")
    }

    @Test
    fun `DI117_aPaymentDateAfterTodayIsAValidationError`() {
        val student = api.monthlyStudent()

        api.record(api.lead(), api.monthlyFee(student, "2026-11", mapOf("paidOn" to "2026-11-20")))
            .isError(400, "validation_error")
    }

    @Test
    fun `CP22_theAssistantTeacherAndStudentsGetForbiddenOnEveryPaymentEndpoint`() {
        val student = api.monthlyStudent()
        val body = api.monthlyFee(student, "2026-11")

        listOf(api.assistant(), api.studentSession(student)).forEach { session ->
            api.preview(session, body).isError(403, "role_not_allowed")
            api.record(session, body).isError(403, "role_not_allowed")
            api.get(session, "/payments").isError(403, "role_not_allowed")
        }
        assertThat(api.paymentCount(student)).isZero()
    }

    @Test
    fun `CP22_withoutATokenPaymentEndpointsAreUnauthorized`() {
        val body = api.monthlyFee(1, "2026-11")

        api.preview(null, body).andExpect { status { isUnauthorized() } }
        api.record(null, body).andExpect { status { isUnauthorized() } }
        api.get(null, "/payments").andExpect { status { isUnauthorized() } }
    }
}
