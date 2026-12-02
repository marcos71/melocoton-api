package ar.melocoton.payments.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.Role
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.LocalDate

/**
 * What the payment endpoint tests share: sessions of each role, calls to the routes and small builders.
 * The clock is the fixed one of [FixedClockTestConfig]: Thursday 2026-11-19, so November's fee (due on the
 * 10th) is overdue and December is a future month.
 */
class PaymentApi(
    private val mvc: MockMvc,
    private val jdbc: JdbcTemplate,
    private val json: ObjectMapper,
    private val tokens: JwtSessionTokens,
) {
    val fixtures = SchemaFixtures(jdbc)

    /** A logged-in person: the account id and its token. */
    class Session(val userId: Long, val token: String)

    private fun sessionOf(userId: Long, role: Role): Session {
        val validFrom = jdbc.queryForObject("SELECT sessions_valid_from FROM app_user WHERE id = ?", Instant::class.java, userId)!!
        return Session(userId, tokens.issue(userId, role, validFrom, FixedClockTestConfig.NOW).value)
    }

    fun lead(): Session = sessionOf(fixtures.user("LEAD_TEACHER"), Role.LEAD_TEACHER)

    fun assistant(): Session = sessionOf(fixtures.user("ASSISTANT_TEACHER"), Role.ASSISTANT_TEACHER)

    /** The session of an existing student account. */
    fun studentSession(studentId: Long): Session = sessionOf(studentId, Role.STUDENT)

    fun monthlyStudent(start: LocalDate = LocalDate.of(2026, 10, 1), active: Boolean = true): Long =
        fixtures.monthlyStudent(startDate = start).also { setActive(it, active) }

    fun dropInStudent(active: Boolean = true): Long = fixtures.dropInStudent().also { setActive(it, active) }

    private fun setActive(userId: Long, active: Boolean) {
        if (!active) jdbc.update("UPDATE app_user SET active = false WHERE id = ?", userId)
    }

    fun get(session: Session?, path: String) = mvc.get("/api/v1$path") {
        session?.let { header(HttpHeaders.AUTHORIZATION, "Bearer ${it.token}") }
    }

    fun post(session: Session?, path: String, body: Any? = null) = mvc.post("/api/v1$path") {
        session?.let { header(HttpHeaders.AUTHORIZATION, "Bearer ${it.token}") }
        body?.let {
            contentType = MediaType.APPLICATION_JSON
            content = if (it is String) it else json.writeValueAsString(it)
        }
    }

    /** The body of a monthly fee payment; [overrides] replaces or adds fields. */
    fun monthlyFee(studentId: Long, period: String, overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        mapOf(
            "studentId" to studentId,
            "concept" to "MONTHLY_FEE",
            "period" to period,
            "amount" to 45000,
            "paidOn" to "2026-11-19",
            "method" to "CASH",
        ) + overrides

    /** The body of a drop-in class payment. */
    fun dropInClass(studentId: Long, bookingId: Long, overrides: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        mapOf(
            "studentId" to studentId,
            "concept" to "DROP_IN_CLASS",
            "bookingId" to bookingId,
            "amount" to 12000,
            "paidOn" to "2026-11-19",
            "method" to "TRANSFER",
        ) + overrides

    fun record(session: Session?, body: Map<String, Any?>) = post(session, "/payments", body)

    fun preview(session: Session?, body: Map<String, Any?>) = post(session, "/payments/preview", body)

    fun jsonOf(result: ResultActionsDsl): JsonNode = json.readTree(result.andReturn().response.contentAsString)

    fun paymentCount(studentId: Long): Int =
        jdbc.queryForObject("SELECT count(*) FROM payment WHERE student_id = ?", Int::class.java, studentId)!!
}
