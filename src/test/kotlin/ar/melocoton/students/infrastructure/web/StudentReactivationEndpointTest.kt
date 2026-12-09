package ar.melocoton.students.infrastructure.web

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
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate

/**
 * Reactivating students and the debt they keep (CU-02 M3, RF-46, DI-59, DI-110). The clock is fixed at Thursday
 * 2026-11-19; the fixture slot is on Tuesdays at 18:00. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class StudentReactivationEndpointTest(
    @Autowired private val mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val json: ObjectMapper,
    @Autowired tokens: ar.melocoton.auth.infrastructure.security.JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val lead = api.lead()
    private val tuesday = "2026-11-24"

    private fun ResultActionsDsl.isError(expected: Int, code: String) = andExpect {
        status { isEqualTo(expected) }
        jsonPath("$.error.code") { value(code) }
    }

    private fun reactivate(student: Long, type: String) = api.post(lead, "/students/$student/reactivate", mapOf("enrollmentType" to type))

    private fun assign(session: PaymentApi.Session, student: Long, slot: Long) = mvc.put("/api/v1/students/$student/fixed-slot") {
        header(HttpHeaders.AUTHORIZATION, "Bearer ${session.token}")
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(mapOf("slotId" to slot))
    }

    private fun inactiveMonthlyWithClosedSeptember(): Long {
        val student = api.monthlyStudent(start = LocalDate.of(2026, 9, 1), active = false)
        api.fixtures.closedSpan(student, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 9, 30))
        return student
    }

    @Test
    fun `CP16_reactivatingWithDebtKeepsTheDebtAndBlocksUntilPaid`() {
        val student = inactiveMonthlyWithClosedSeptember()
        val slot = api.fixtures.slot()

        reactivate(student, "MONTHLY").andExpect { status { isOk() } }
        api.get(lead, "/students/$student/payments").andExpect {
            jsonPath("$.paymentStanding") { value("IN_ARREARS") }
            jsonPath("$.owedMonths[0]") { value("2026-09") }
        }
        assign(lead, student, slot).isError(409, "in_arrears")

        api.record(lead, api.monthlyFee(student, "2026-09")).andExpect { status { isCreated() } }
        assign(lead, student, slot).andExpect { status { isOk() } }
    }

    @Test
    fun `DI110_reactivatedDropInWithOldDebtCannotBookDropIn`() {
        val student = api.dropInStudent(active = false)
        api.fixtures.closedSpan(student, LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 30), enrollmentChange = true)
        val slot = api.fixtures.slot()

        reactivate(student, "DROP_IN").andExpect { status { isOk() } }

        api.post(lead, "/students/$student/drop-in-bookings", mapOf("slotId" to slot, "lessonDate" to tuesday)).isError(409, "in_arrears")
    }

    @Test
    fun `DI110_regularCurrentSpanDebtDoesNotBlockAssignment`() {
        val student = api.monthlyStudent(start = LocalDate.of(2026, 9, 1))
        val slot = api.fixtures.slot()

        assign(lead, student, slot).andExpect { status { isOk() } }
    }

    @Test
    fun `RF46_reactivatedMonthlyHasNoFixedSlotAndStartsToday`() {
        val student = inactiveMonthlyWithClosedSeptember()

        reactivate(student, "MONTHLY").andExpect {
            status { isOk() }
            jsonPath("$.active") { value(true) }
            jsonPath("$.enrollmentType") { value("MONTHLY") }
            jsonPath("$.fixedSlot") { doesNotExist() }
        }

        val start = jdbc.queryForObject("SELECT monthly_start_date FROM student WHERE user_id = ?", LocalDate::class.java, student)
        assertThat(start).isEqualTo(LocalDate.of(2026, 11, 19))
    }

    @Test
    fun `RF46_reactivatingAnActiveStudentIsAConflict`() {
        val student = api.monthlyStudent()

        reactivate(student, "DROP_IN").isError(409, "status_conflict")
    }

    @Test
    fun `DI59_takenStudentEmailCarriesIdAndName`() {
        val student = api.dropInStudent(active = false)
        val name = jdbc.queryForObject("SELECT name FROM app_user WHERE id = ?", String::class.java, student)
        val email = jdbc.queryForObject("SELECT email FROM app_user WHERE id = ?", String::class.java, student)

        api.post(lead, "/students", mapOf("name" to "Ana", "email" to email, "phone" to "1100000000", "enrollmentType" to "DROP_IN")).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("email_already_used") }
            jsonPath("$.error.details.studentId") { value(student) }
            jsonPath("$.error.details.studentName") { value(name) }
        }
    }

    @Test
    fun `DI59_takenTeacherEmailHasNoDetails`() {
        val teacher = api.fixtures.user("ASSISTANT_TEACHER")
        val email = jdbc.queryForObject("SELECT email FROM app_user WHERE id = ?", String::class.java, teacher)

        api.post(lead, "/students", mapOf("name" to "Ana", "email" to email, "phone" to "1100000000", "enrollmentType" to "DROP_IN")).andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("email_already_used") }
            jsonPath("$.error.details") { doesNotExist() }
        }
    }
}
