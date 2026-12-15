package ar.melocoton.jobs.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.Role
import ar.melocoton.shared.infrastructure.security.ServiceTokenProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * POST /api/v1/jobs/close-attendance end to end against the test database (D-55, RF-59). Each test is
 * rolled back. The clock is fixed at Thursday 2026-11-19, 12:00 in Buenos Aires.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class JobEndpointTest(
    @Autowired private val mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val tokens: JwtSessionTokens,
    @Autowired private val serviceToken: ServiceTokenProperties,
) {
    private val fixtures = SchemaFixtures(jdbc)

    private fun teacherSessionToken(): String {
        val id = jdbc.queryForObject(
            """INSERT INTO app_user (name, email, password_hash, role, phone, active)
               VALUES ('Nana', ?, 'hash', 'LEAD_TEACHER', '1100000000', true) RETURNING id""",
            Long::class.javaObjectType, "${UUID.randomUUID()}@test.local",
        )!!
        val validFrom = jdbc.queryForObject("SELECT sessions_valid_from FROM app_user WHERE id = ?", Instant::class.java, id)!!
        return tokens.issue(id, Role.LEAD_TEACHER, validFrom, FixedClockTestConfig.NOW).value
    }

    private fun closeAttendance(bearer: String?) = mvc.post("/api/v1/jobs/close-attendance") {
        bearer?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
    }

    private fun applyScheduledWithdrawals(bearer: String?) = mvc.post("/api/v1/jobs/apply-scheduled-withdrawals") {
        bearer?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
    }

    private fun ResultActionsDsl.isNotAuthenticated() = andExpect {
        status { isUnauthorized() }
        jsonPath("$.error.code") { value("not_authenticated") }
    }

    @Test
    fun `D55_withoutTokenIs401`() {
        closeAttendance(null).isNotAuthenticated()
    }

    @Test
    fun `D55_wrongTokenIs401`() {
        closeAttendance("not-the-service-token").isNotAuthenticated()
    }

    @Test
    fun `D55_teacherSessionIs401OnJobs`() {
        closeAttendance(teacherSessionToken()).isNotAuthenticated()
    }

    @Test
    fun `D55_serviceTokenIs401OnTeacherEndpoints`() {
        mvc.get("/api/v1/today") {
            header(HttpHeaders.AUTHORIZATION, "Bearer ${serviceToken.serviceToken}")
        }.isNotAuthenticated()
    }

    @Test
    fun `RF59_closeAttendanceReturnsJobRun`() {
        val slot = fixtures.slot()
        val booking = fixtures.booking(fixtures.monthlyStudent(slot), slot, date = LocalDate.of(2005, 5, 10))

        closeAttendance(serviceToken.serviceToken).andExpect {
            status { isOk() }
            jsonPath("$.job") { value("close-attendance") }
            jsonPath("$.affected") { isNumber() }
            jsonPath("$.ranAt") { value("2026-11-19T15:00:00Z") }
        }

        val status = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, booking)
        assertThat(status).isEqualTo("UNRECORDED")
    }

    @Test
    fun `D55_applyScheduledWithdrawalsWithoutTokenIs401`() {
        applyScheduledWithdrawals(null).isNotAuthenticated()
        applyScheduledWithdrawals(teacherSessionToken()).isNotAuthenticated()
    }

    @Test
    fun `DI187_applyScheduledWithdrawalsReturnsJobRun`() {
        applyScheduledWithdrawals(serviceToken.serviceToken).andExpect {
            status { isOk() }
            jsonPath("$.job") { value("apply-scheduled-withdrawals") }
            jsonPath("$.affected") { isNumber() }
            jsonPath("$.ranAt") { value("2026-11-19T15:00:00Z") }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["expire-counter-proposals", "expire-pending-requests", "expire-absences", "extend-rolling-window", "close-interrupted-ai-calls"])
    fun `D55_newJobsWithoutTokenAre401`(job: String) {
        postJob(job, null).isNotAuthenticated()
        postJob(job, teacherSessionToken()).isNotAuthenticated()
    }

    @ParameterizedTest
    @ValueSource(strings = ["expire-counter-proposals", "expire-pending-requests", "expire-absences", "extend-rolling-window", "close-interrupted-ai-calls"])
    fun `RNF18_eachNewJob_returnsJobAffectedRanAt`(job: String) {
        postJob(job, serviceToken.serviceToken).andExpect {
            status { isOk() }
            jsonPath("$.job") { value(job) }
            jsonPath("$.affected") { isNumber() }
            jsonPath("$.ranAt") { value("2026-11-19T15:00:00Z") }
        }
    }

    private fun postJob(job: String, bearer: String?) = mvc.post("/api/v1/jobs/$job") {
        bearer?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
    }
}
