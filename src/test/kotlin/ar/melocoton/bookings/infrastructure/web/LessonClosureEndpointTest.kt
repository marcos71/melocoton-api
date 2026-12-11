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
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.ResultActionsDsl
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.LocalDate

/**
 * Previewing and closing a lesson end to end against the test database (CU-19, RF-51, CP-14, DI-198). The clock is fixed
 * at Thursday 2026-11-19, 12:00 in Buenos Aires, so the window ends on 2027-01-31. The slot is on Tuesdays at 18:00.
 * Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class LessonClosureEndpointTest(
    @Autowired private val mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val json: ObjectMapper,
    @Autowired private val tokens: JwtSessionTokens,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val slot = fixtures.slot()
    private val lessonDate = LocalDate.of(2026, 12, 1)

    private fun tokenOf(role: Role): String {
        val userId = fixtures.user(role.name)
        val validFrom = jdbc.queryForObject("SELECT sessions_valid_from FROM app_user WHERE id = ?", Instant::class.java, userId)!!
        return tokens.issue(userId, role, validFrom, FixedClockTestConfig.NOW).value
    }

    private val lead get() = tokenOf(Role.LEAD_TEACHER)

    private fun close(token: String?, date: LocalDate = lessonDate, reason: String? = "Feriado", slotId: Long = slot) =
        mvc.post("/api/v1/slots/$slotId/lessons/$date/close") {
            token?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(if (reason == null) emptyMap<String, Any>() else mapOf("reason" to reason))
        }

    private fun impact(token: String?, date: LocalDate = lessonDate) =
        mvc.get("/api/v1/slots/$slot/lessons/$date/closure-impact") {
            token?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
        }

    private fun ResultActionsDsl.isError(status: Int, code: String) = andExpect {
        status { isEqualTo(status) }
        jsonPath("$.error.code") { value(code) }
    }

    private fun scheduledOn(date: LocalDate) =
        jdbc.queryForObject("SELECT count(*) FROM booking WHERE slot_id = ? AND lesson_date = ? AND status = 'SCHEDULED'", Int::class.java, slot, date)

    private fun closureCount() = jdbc.queryForObject("SELECT count(*) FROM lesson_closure WHERE slot_id = ?", Int::class.java, slot)

    @Test
    fun `CP14_closeEndToEnd`() {
        val fixedStudent = fixtures.monthlyStudent(slot)
        fixtures.booking(fixedStudent, slot, date = lessonDate)
        val dropInStudent = fixtures.dropInStudent()
        fixtures.booking(dropInStudent, slot, type = "DROP_IN", date = lessonDate)

        close(lead, reason = "  Corte de luz ").andExpect {
            status { isOk() }
            jsonPath("$.closure.id") { isNumber() }
            jsonPath("$.closure.slotId") { value(slot) }
            jsonPath("$.closure.lessonDate") { value("2026-12-01") }
            jsonPath("$.closure.reason") { value("Corte de luz") }
            jsonPath("$.closure.createdAt") { isString() }
            jsonPath("$.fixedBookings") { value(1) }
            jsonPath("$.makeupBookings") { value(0) }
            jsonPath("$.dropInBookings") { value(1) }
            jsonPath("$.makeupRequests") { value(0) }
            jsonPath("$.dropIns.length()") { value(1) }
            jsonPath("$.dropIns[0].studentId") { value(dropInStudent) }
            jsonPath("$.dropIns[0].phone") { value("1100000000") }
        }

        assertThat(scheduledOn(lessonDate)).isZero()
        assertThat(closureCount()).isEqualTo(1)
    }

    @Test
    fun `CU19_1b_secondCloseIs409LessonAlreadyClosed`() {
        close(lead).andExpect { status { isOk() } }

        close(lead, reason = "Otra vez").isError(409, "lesson_already_closed")

        assertThat(closureCount()).isEqualTo(1)
    }

    @Test
    fun `CU19_1a_startedLessonIs409`() {
        close(lead, date = LocalDate.of(2026, 11, 17)).isError(409, "lesson_already_started")

        assertThat(closureCount()).isZero()
    }

    @Test
    fun `RF51_blankReasonIs400`() {
        close(lead, reason = "   ").isError(400, "validation_error")
        close(lead, reason = "a".repeat(501)).isError(400, "validation_error")
        close(lead, reason = null).isError(400, "validation_error")

        assertThat(closureCount()).isZero()
    }

    @Test
    fun `DI198_beyondWindowIs400`() {
        // 2027-02-02 is a Tuesday after the window end (2027-01-31).
        close(lead, date = LocalDate.of(2027, 2, 2)).isError(400, "invalid_lesson_date")
        close(lead, date = lessonDate.plusDays(1)).isError(400, "invalid_lesson_date")
    }

    @Test
    fun `RF51_inactiveSlotIs409`() {
        jdbc.update("UPDATE slot SET active = false WHERE id = ?", slot)

        close(lead).isError(409, "status_conflict")
    }

    @Test
    fun `RF51_unknownSlotIs404`() {
        close(lead, slotId = Long.MAX_VALUE).isError(404, "not_found")
    }

    @Test
    fun `RF51_assistantTeacherIs403`() {
        close(tokenOf(Role.ASSISTANT_TEACHER)).isError(403, "role_not_allowed")
        impact(tokenOf(Role.ASSISTANT_TEACHER)).isError(403, "role_not_allowed")
    }

    @Test
    fun `RF51_withoutSessionIs401`() {
        close(null).andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `CU19_2_impactMatchesTheLesson`() {
        val fixedStudent = fixtures.monthlyStudent(slot)
        fixtures.booking(fixedStudent, slot, date = lessonDate)
        val dropIn = fixtures.dropInStudent()
        fixtures.booking(dropIn, slot, type = "DROP_IN", date = lessonDate)
        fixtures.booking(fixtures.dropInStudent(), slot, type = "DROP_IN", date = lessonDate.plusWeeks(1))

        impact(lead).andExpect {
            status { isOk() }
            jsonPath("$.slotId") { value(slot) }
            jsonPath("$.lessonDate") { value("2026-12-01") }
            jsonPath("$.startTime") { value("18:00") }
            jsonPath("$.endTime") { value("20:00") }
            jsonPath("$.fixedBookings") { value(1) }
            jsonPath("$.makeupBookings") { value(0) }
            jsonPath("$.openRequests") { value(0) }
            jsonPath("$.dropIns.length()") { value(1) }
            jsonPath("$.dropIns[0].studentId") { value(dropIn) }
        }
        assertThat(scheduledOn(lessonDate)).isEqualTo(2)
    }

    @Test
    fun `CU19_2_impactOfAClosedLessonIs409`() {
        close(lead).andExpect { status { isOk() } }

        impact(lead).isError(409, "lesson_already_closed")
    }
}
