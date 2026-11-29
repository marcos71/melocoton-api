package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.Role
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * GET /api/v1/today end to end against the test database (CU-05, RF-41, RF-62, D-29). The clock is fixed at
 * Thursday 2026-11-19, 12:00 in Buenos Aires. Each test is rolled back. Other tests may leave committed
 * slots behind, so the tests narrow by their own slot.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class TodayEndpointTest(
    @Autowired private val mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val json: ObjectMapper,
    @Autowired private val tokens: JwtSessionTokens,
) {
    private val fixtures = SchemaFixtures(jdbc)

    private fun tokenFor(role: Role): String {
        val id = jdbc.queryForObject(
            """INSERT INTO app_user (name, email, password_hash, role, phone, active)
               VALUES ('Docente', ?, 'hash', ?, '1100000000', true) RETURNING id""",
            Long::class.javaObjectType, "${UUID.randomUUID()}@test.local", role.name,
        )!!
        val validFrom = jdbc.queryForObject("SELECT sessions_valid_from FROM app_user WHERE id = ?", java.time.Instant::class.java, id)!!
        return tokens.issue(id, role, validFrom, FixedClockTestConfig.NOW).value
    }

    /** A Thursday slot that started at 11:00, with a fixed booking today and an in-progress piece. */
    private fun lessonWithOneStudent(): Long {
        val slotId = jdbc.queryForObject(
            "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (4, '11:00', '13:00') RETURNING id", Long::class.java,
        )!!
        val studentId = fixtures.monthlyStudent(slotId)
        fixtures.booking(studentId, slotId, date = FixedClockTestConfig.TODAY)
        fixtures.piece(studentId, name = "Cuenco")
        return slotId
    }

    private fun today(token: String?) = mvc.get("/api/v1/today") {
        token?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
    }

    private fun lessonNode(result: ResultActionsDsl, slotId: Long): JsonNode =
        json.readTree(result.andReturn().response.contentAsString)["lessons"].values().single { it["slotId"].asLong() == slotId }

    @Test
    fun `RF41_leadTeacherGetsToday`() {
        val slotId = lessonWithOneStudent()

        val result = today(tokenFor(Role.LEAD_TEACHER)).andExpect {
            status { isOk() }
            jsonPath("$.date") { value("2026-11-19") }
        }

        val lesson = lessonNode(result, slotId)
        assertThat(lesson["startTime"].asString()).isEqualTo("11:00")
        assertThat(lesson["endTime"].asString()).isEqualTo("13:00")
        assertThat(lesson["phase"].asString()).isEqualTo("IN_PROGRESS")
        assertThat(lesson["capacity"].asInt()).isEqualTo(12)
        assertThat(lesson["occupancy"].asInt()).isEqualTo(1)
        assertThat(lesson["expectedCount"].asInt()).isEqualTo(1)
        assertThat(lesson["pendingAttendanceCount"].asInt()).isEqualTo(1)
        val booking = lesson["bookings"][0]
        assertThat(booking["type"].asString()).isEqualTo("FIXED")
        assertThat(booking["status"].asString()).isEqualTo("SCHEDULED")
        assertThat(booking["allowedMarks"].values().map { it.asString() }).containsExactlyInAnyOrder("PRESENT", "ABSENT")
        assertThat(booking["undoAllowed"].asBoolean()).isFalse()
        assertThat(booking["prepaymentStatus"].isNull).isTrue()
        assertThat(booking["pieces"][0]["name"].asString()).isEqualTo("Cuenco")
        assertThat(booking["pieces"][0]["pendingAction"].asString()).isEqualTo("BISQUE_FIRING")
        assertThat(booking["pieces"][0]["advanceTo"].asString()).isEqualTo("BISQUE_FIRED")
    }

    @Test
    fun `RF62_assistantTeacherGetsTodayWithOnlyNameAndPhone`() {
        val slotId = lessonWithOneStudent()

        val result = today(tokenFor(Role.ASSISTANT_TEACHER)).andExpect { status { isOk() } }

        val lesson = lessonNode(result, slotId)
        val booking = lesson["bookings"][0]
        assertThat(lesson.propertyNames()).containsExactlyInAnyOrder(
            "slotId", "startTime", "endTime", "phase", "capacity", "occupancy", "overbooked",
            "expectedCount", "pendingAttendanceCount", "bookings",
        )
        assertThat(booking.propertyNames()).containsExactlyInAnyOrder(
            "id", "type", "status", "allowedMarks", "undoAllowed", "student", "prepaymentStatus", "pieces",
        )
        assertThat(booking["student"].propertyNames()).containsExactlyInAnyOrder("id", "name", "phone")
        assertThat(booking["student"]["phone"].asString()).isEqualTo("1100000000")
        assertThat(booking["pieces"][0].propertyNames()).containsExactlyInAnyOrder(
            "id", "name", "status", "pendingAction", "advanceTo",
        )
    }

    @Test
    fun `RF43_noSlotsTodayAnswersTheNextLesson`() {
        jdbc.update("UPDATE slot SET active = false")
        val friday = jdbc.queryForObject(
            "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (5, '17:00', '19:00') RETURNING id", Long::class.java,
        )!!

        today(tokenFor(Role.LEAD_TEACHER)).andExpect {
            status { isOk() }
            jsonPath("$.lessons.length()") { value(0) }
            jsonPath("$.nextLesson.slotId") { value(friday) }
            jsonPath("$.nextLesson.lessonDate") { value("2026-11-20") }
            jsonPath("$.nextLesson.startTime") { value("17:00") }
            jsonPath("$.nextLesson.endTime") { value("19:00") }
        }
    }

    @Test
    fun `CU05_studentGets403`() {
        today(tokenFor(Role.STUDENT)).andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("role_not_allowed") }
        }
    }

    @Test
    fun `CU05_withoutTokenIs401`() {
        today(null).andExpect { status { isUnauthorized() } }
    }
}
