package ar.melocoton.students.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.payments.infrastructure.web.PaymentApi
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

/**
 * The payment standing on the student profile (DI-46, RN-12, DI-121, DI-122), with the clock fixed at 2026-11-19
 * (the standing depends on today, unlike the rest of the profile tests). Each test is rolled back and uses its own students.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class StudentProfileStandingEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val lead = api.lead()

    @Test
    fun `DI46_theProfileShowsTheStandingOfAMonthlyStudent`() {
        val upToDate = api.monthlyStudent(start = LocalDate.of(2026, 11, 1))
        val inArrears = api.monthlyStudent(start = LocalDate.of(2026, 9, 1))
        api.record(lead, api.monthlyFee(upToDate, "2026-11")).andExpect { status { isCreated() } }
        api.record(lead, api.monthlyFee(inArrears, "2026-10")).andExpect { status { isCreated() } }

        api.get(lead, "/students/$upToDate").andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { value("UP_TO_DATE") }
            jsonPath("$.owedMonths.length()") { value(0) }
        }
        api.get(lead, "/students/$inArrears").andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { value("IN_ARREARS") }
            jsonPath("$.owedMonths.length()") { value(2) }
            jsonPath("$.owedMonths[0]") { value("2026-09") }
            jsonPath("$.owedMonths[1]") { value("2026-11") }
        }
    }

    @Test
    fun `DI46_aDropInProfileHasNoStanding`() {
        api.get(lead, "/students/${api.dropInStudent()}").andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { doesNotExist() }
            jsonPath("$.owedMonths.length()") { value(0) }
        }
    }

    @Test
    fun `DI122_anInactiveStudentsProfileHasNoStanding`() {
        val inactive = api.monthlyStudent(start = LocalDate.of(2026, 9, 1), active = false)

        api.get(lead, "/students/$inactive").andExpect {
            status { isOk() }
            jsonPath("$.active") { value(false) }
            jsonPath("$.paymentStanding") { doesNotExist() }
            jsonPath("$.owedMonths.length()") { value(0) }
        }
    }

    @Test
    fun `DI174_profileOfInactiveExMonthlyHasAStanding`() {
        val inactive = api.monthlyStudent(start = LocalDate.of(2026, 9, 1), active = false)
        api.fixtures.closedSpan(inactive, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30))

        api.get(lead, "/students/$inactive").andExpect {
            status { isOk() }
            jsonPath("$.active") { value(false) }
            jsonPath("$.paymentStanding") { value("IN_ARREARS") }
            jsonPath("$.owedMonths[0]") { value("2026-09") }
        }
    }

    @Test
    fun `DI174_profileOfDropInExMonthlyHasAStanding`() {
        val dropIn = api.dropInStudent()
        api.fixtures.closedSpan(dropIn, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 30), enrollmentChange = true)

        api.get(lead, "/students/$dropIn").andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { value("IN_ARREARS") }
            jsonPath("$.owedMonths.length()") { value(2) }
        }
    }
}
