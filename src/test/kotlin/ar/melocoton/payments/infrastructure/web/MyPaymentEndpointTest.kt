package ar.melocoton.payments.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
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

/** The student's own payment route, end to end (RF-36; CU-17; CP-22). The clock is fixed at 2026-11-19. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class MyPaymentEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)

    @Test
    fun `CU17_theStudentSeesOnlyTheirOwnPayments`() {
        val lead = api.lead()
        val mine = api.monthlyStudent(start = LocalDate.of(2026, 10, 1))
        val other = api.monthlyStudent(start = LocalDate.of(2026, 10, 1))
        api.record(lead, api.monthlyFee(mine, "2026-10")).andExpect { status { isCreated() } }
        api.record(lead, api.monthlyFee(other, "2026-10")).andExpect { status { isCreated() } }
        api.record(lead, api.monthlyFee(other, "2026-11")).andExpect { status { isCreated() } }

        api.get(api.studentSession(mine), "/students/me/payments").andExpect {
            status { isOk() }
            jsonPath("$.payments.length()") { value(1) }
            jsonPath("$.payments[0].student.id") { value(mine) }
            jsonPath("$.paymentStanding") { value("IN_ARREARS") }
            jsonPath("$.owedMonths[0]") { value("2026-11") }
        }
    }

    @Test
    fun `CU17_aDropInStudentSeesEachOfTheirBookingsPrepaidOrNot`() {
        val lead = api.lead()
        val dropIn = api.dropInStudent()
        val slot = api.fixtures.slot()
        val paid = api.fixtures.booking(dropIn, slot, type = "DROP_IN", date = LocalDate.of(2026, 12, 1))
        api.fixtures.booking(dropIn, slot, type = "DROP_IN", date = LocalDate.of(2026, 12, 8))
        api.record(lead, api.dropInClass(dropIn, paid)).andExpect { status { isCreated() } }

        api.get(api.studentSession(dropIn), "/students/me/payments").andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { doesNotExist() }
            jsonPath("$.dropInBookings[0].prepaymentStatus") { value("PREPAID") }
            jsonPath("$.dropInBookings[1].prepaymentStatus") { value("NOT_PREPAID") }
        }
    }

    @Test
    fun `CP22_teachersCannotUseTheStudentsOwnPaymentsRoute`() {
        listOf(api.lead(), api.assistant()).forEach { session ->
            api.get(session, "/students/me/payments").andExpect {
                status { isForbidden() }
                jsonPath("$.error.code") { value("role_not_allowed") }
            }
        }
        api.get(null, "/students/me/payments").andExpect { status { isUnauthorized() } }
    }
}
