package ar.melocoton.assistant.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.Role
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.ObjectMapper
import java.time.Instant

/** What the assistant endpoint tests share: sessions, the routes and a few checks on `ai_call`. */
class AssistantApi(
    private val mvc: MockMvc,
    private val jdbc: JdbcTemplate,
    private val json: ObjectMapper,
    private val tokens: JwtSessionTokens,
) {
    val fixtures = SchemaFixtures(jdbc)

    class Session(val userId: Long, val token: String)

    private fun sessionOf(userId: Long, role: Role): Session {
        val validFrom = jdbc.queryForObject("SELECT sessions_valid_from FROM app_user WHERE id = ?", Instant::class.java, userId)!!
        return Session(userId, tokens.issue(userId, role, validFrom, FixedClockTestConfig.NOW).value)
    }

    fun student(): Session = sessionOf(fixtures.monthlyStudent(), Role.STUDENT)

    fun lead(): Session = sessionOf(fixtures.user("LEAD_TEACHER"), Role.LEAD_TEACHER)

    fun ask(session: Session, body: Map<String, Any?> = emptyMap()) = mvc.post("/api/v1/students/me/assistant/ideas") {
        header(HttpHeaders.AUTHORIZATION, "Bearer ${session.token}")
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(body)
    }

    fun usage(session: Session) = mvc.get("/api/v1/students/me/assistant/usage") {
        header(HttpHeaders.AUTHORIZATION, "Bearer ${session.token}")
    }

    fun seedIdeas(session: Session) = mvc.get("/api/v1/assistant/seed-ideas") {
        header(HttpHeaders.AUTHORIZATION, "Bearer ${session.token}")
    }

    /** A row of the fixed month (2026-11), already finished. */
    fun insertCall(studentId: Long, result: String, model: String? = "fake-model", costUsd: String = "0", minutesAgo: Long = 60) {
        jdbc.update(
            "INSERT INTO ai_call (student_id, created_at, model, cost_usd, result) VALUES (?, ?, ?, ?::numeric, ?)",
            studentId, java.sql.Timestamp.from(FixedClockTestConfig.NOW.minusSeconds(minutesAgo * 60)), model, costUsd, result,
        )
    }

    fun rows(studentId: Long): Int =
        jdbc.queryForObject("SELECT count(*) FROM ai_call WHERE student_id = ?", Int::class.java, studentId)!!

    fun rows(studentId: Long, result: String): Int = jdbc.queryForObject(
        "SELECT count(*) FROM ai_call WHERE student_id = ? AND result = ?", Int::class.java, studentId, result,
    )!!
}
