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
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper

/** The student asks for and cancels the withdrawal (CU-10, RF-20, RN-07, DI-176). Each test is rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class MyWithdrawalEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val path = "/students/me/withdrawal-requests"

    private fun fixedStudent() = api.fixtures.monthlyStudent(slotId = api.fixtures.slot())

    private fun ResultActionsDsl.isError(expected: Int, code: String) = andExpect {
        status { isEqualTo(expected) }
        jsonPath("$.error.code") { value(code) }
    }

    @Test
    fun `RF20_monthlyWithFixedSlotCreatesAPendingRequest`() {
        val student = fixedStudent()

        api.post(api.studentSession(student), path, mapOf("reason" to "  Me mudo  ")).andExpect {
            status { isCreated() }
            jsonPath("$.status") { value("PENDING") }
            jsonPath("$.reason") { value("Me mudo") }
            jsonPath("$.resolvedAt") { doesNotExist() }
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM withdrawal_request WHERE student_id = ? AND status = 'PENDING'", Int::class.java, student)).isEqualTo(1)
        api.get(api.studentSession(student), path).andExpect {
            status { isOk() }
            jsonPath("$.items.length()") { value(1) }
        }
    }

    @Test
    fun `RF20_canRequestOnlyForMonthlyWithFixedSlot`() {
        fun canRequest(student: Long) =
            api.jsonOf(api.get(api.studentSession(student), path).andExpect { status { isOk() } })["canRequest"].asBoolean()

        assertThat(canRequest(fixedStudent())).isTrue()
        assertThat(canRequest(api.monthlyStudent())).isFalse()
        assertThat(canRequest(api.dropInStudent())).isFalse()
    }

    @Test
    fun `RF20_reasonLongerThan500IsAValidationError`() {
        api.post(api.studentSession(fixedStudent()), path, mapOf("reason" to "a".repeat(501))).isError(400, "validation_error")
    }

    @Test
    fun `RF20_secondPendingIsRejected`() {
        val session = api.studentSession(fixedStudent())
        api.post(session, path).andExpect { status { isCreated() } }

        api.post(session, path).isError(409, "withdrawal_already_requested")
    }

    @Test
    fun `RF20_dropInCannotRequest`() {
        api.post(api.studentSession(api.dropInStudent()), path).isError(409, "not_monthly_with_fixed_slot")
    }

    @Test
    fun `RF20_aMonthlyStudentWithoutFixedSlotCannotRequest`() {
        api.post(api.studentSession(api.monthlyStudent()), path).isError(409, "not_monthly_with_fixed_slot")
    }

    @Test
    fun `RF20_studentCancelsWhilePending`() {
        val session = api.studentSession(fixedStudent())
        val id = api.jsonOf(api.post(session, path))["id"].asLong()

        api.post(session, "$path/$id/cancel").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.closeReason") { value("CANCELLATION") }
        }
        // Once cancelled, a new request is allowed.
        api.post(session, path).andExpect { status { isCreated() } }
    }

    @Test
    fun `RF20_cancelAfterAppliedIsAConflict`() {
        val student = fixedStudent()
        val id = api.jsonOf(api.post(api.studentSession(student), path))["id"].asLong()
        api.post(api.lead(), "/withdrawal-requests/$id/apply").andExpect { status { isOk() } }

        // The student is inactive now, so the session is gone: undo it to reach the request rule itself.
        jdbc.update("UPDATE app_user SET active = true WHERE id = ?", student)
        api.post(api.studentSession(student), "$path/$id/cancel").isError(409, "status_conflict")
    }

    @Test
    fun `RF20_cannotCancelAnotherStudentsRequest`() {
        val owner = api.studentSession(fixedStudent())
        val id = api.jsonOf(api.post(owner, path))["id"].asLong()

        api.post(api.studentSession(fixedStudent()), "$path/$id/cancel").isError(404, "not_found")
        assertThat(jdbc.queryForObject("SELECT status FROM withdrawal_request WHERE id = ?", String::class.java, id)).isEqualTo("PENDING")
    }

    @Test
    fun `RF20_theRoutesAreTheStudentsAlone`() {
        api.get(api.lead(), path).andExpect { status { isForbidden() } }
        api.get(null, path).andExpect { status { isUnauthorized() } }
    }
}
