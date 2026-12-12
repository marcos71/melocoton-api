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
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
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
            "closed", "closureReason", "expectedCount", "pendingAttendanceCount", "bookings",
        )
        assertThat(booking.propertyNames()).containsExactlyInAnyOrder(
            "id", "type", "status", "allowedMarks", "student", "prepaymentStatus", "pieces",
        )
        assertThat(booking["student"].propertyNames()).containsExactlyInAnyOrder("id", "name", "phone")
        assertThat(booking["student"]["phone"].asString()).isEqualTo("1100000000")
        assertThat(booking["pieces"][0].propertyNames()).containsExactlyInAnyOrder(
            "id", "name", "status", "pendingAction", "advanceTo",
        )
    }

    /** A Thursday slot for the payment tests; returns it with the bookings of one student per kind. */
    private fun studentBooking(slotId: Long, studentId: Long, type: String = "FIXED") =
        fixtures.booking(studentId, slotId, type = type, date = FixedClockTestConfig.TODAY)

    private fun thursdaySlot(): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (4, '11:00', '13:00') RETURNING id", Long::class.java,
    )!!

    private fun bookingOf(result: ResultActionsDsl, slotId: Long, studentId: Long): JsonNode =
        lessonNode(result, slotId)["bookings"].values().single { it["student"]["id"].asLong() == studentId }

    @Test
    fun `DI93_theLeadTeacherSeesTheStandingOfMonthlyStudentsOnToday`() {
        val slotId = thursdaySlot()
        val lead = fixtures.user("LEAD_TEACHER")
        val inArrears = fixtures.monthlyStudent(slotId, startDate = LocalDate.of(2026, 10, 1))
        val upToDate = fixtures.monthlyStudent(slotId, startDate = LocalDate.of(2026, 11, 1))
        val inactive = fixtures.monthlyStudent(slotId, startDate = LocalDate.of(2026, 10, 1))
        val dropIn = fixtures.dropInStudent()
        fixtures.monthlyPayment(upToDate, lead)
        jdbc.update("UPDATE app_user SET active = false WHERE id = ?", inactive)
        listOf(inArrears, upToDate, inactive).forEach { studentBooking(slotId, it) }
        studentBooking(slotId, dropIn, type = "DROP_IN")

        val result = today(tokenFor(Role.LEAD_TEACHER)).andExpect { status { isOk() } }

        assertThat(bookingOf(result, slotId, inArrears)["paymentStanding"].asString()).isEqualTo("IN_ARREARS")
        assertThat(bookingOf(result, slotId, upToDate)["paymentStanding"].asString()).isEqualTo("UP_TO_DATE")
        assertThat(bookingOf(result, slotId, inactive).has("paymentStanding")).isFalse()
        assertThat(bookingOf(result, slotId, dropIn).has("paymentStanding")).isFalse()
    }

    @Test
    fun `DI93_D29_theAssistantTeacherGetsNoPaymentStandingOnToday`() {
        val slotId = thursdaySlot()
        studentBooking(slotId, fixtures.monthlyStudent(slotId, startDate = LocalDate.of(2026, 10, 1)))
        studentBooking(slotId, fixtures.dropInStudent(), type = "DROP_IN")

        val result = today(tokenFor(Role.ASSISTANT_TEACHER)).andExpect { status { isOk() } }

        val bookings = json.readTree(result.andReturn().response.contentAsString)["lessons"].values().flatMap { it["bookings"].values() }
        assertThat(bookings).isNotEmpty
        assertThat(bookings.none { it.has("paymentStanding") }).isTrue()
    }

    @Test
    fun `RN11_aDropInPaidThroughTheApiShowsPrepaidOnToday`() {
        val slotId = thursdaySlot()
        val dropIn = fixtures.dropInStudent()
        val booking = studentBooking(slotId, dropIn, type = "DROP_IN")
        val lead = tokenFor(Role.LEAD_TEACHER)
        val body = mapOf(
            "studentId" to dropIn, "concept" to "DROP_IN_CLASS", "bookingId" to booking,
            "amount" to 12000, "paidOn" to "2026-11-19", "method" to "CASH",
        )
        assertThat(bookingOf(today(lead), slotId, dropIn)["prepaymentStatus"].asString()).isEqualTo("NOT_PREPAID")

        mvc.post("/api/v1/payments") {
            header(HttpHeaders.AUTHORIZATION, "Bearer $lead")
            contentType = MediaType.APPLICATION_JSON
            content = json.writeValueAsString(body)
        }.andExpect { status { isCreated() } }

        assertThat(bookingOf(today(lead), slotId, dropIn)["prepaymentStatus"].asString()).isEqualTo("PREPAID")
        assertThat(bookingOf(today(tokenFor(Role.ASSISTANT_TEACHER)), slotId, dropIn)["prepaymentStatus"].asString())
            .isEqualTo("PREPAID")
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
    fun `RF51_closedLessonListedAsClosedWithNoBookings`() {
        val closed = lessonWithOneStudent()
        val open = lessonWithOneStudent()
        fixtures.lessonClosure(closed, FixedClockTestConfig.TODAY, reason = "Feriado")
        jdbc.update("UPDATE booking SET status = 'CANCELLED', cancellation_reason = 'WORKSHOP_CLOSURE' WHERE slot_id = ?", closed)

        val result = today(tokenFor(Role.LEAD_TEACHER)).andExpect { status { isOk() } }

        val closedLesson = lessonNode(result, closed)
        assertThat(closedLesson["closed"].asBoolean()).isTrue()
        assertThat(closedLesson["closureReason"].asString()).isEqualTo("Feriado")
        assertThat(closedLesson["bookings"].size()).isZero()
        val openLesson = lessonNode(result, open)
        assertThat(openLesson["closed"].asBoolean()).isFalse()
        assertThat(openLesson["closureReason"].isNull).isTrue()
    }

    @Test
    fun `RF51_assistantTeacherSeesTheClosureReason`() {
        val closed = lessonWithOneStudent()
        fixtures.lessonClosure(closed, FixedClockTestConfig.TODAY, reason = "Feriado")

        val result = today(tokenFor(Role.ASSISTANT_TEACHER)).andExpect { status { isOk() } }

        assertThat(lessonNode(result, closed)["closureReason"].asString()).isEqualTo("Feriado")
    }

    @Test
    fun `DI199_nextLessonSkipsClosedLesson`() {
        jdbc.update("UPDATE slot SET active = false")
        val friday = jdbc.queryForObject(
            "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (5, '17:00', '19:00') RETURNING id", Long::class.java,
        )!!
        fixtures.lessonClosure(friday, LocalDate.of(2026, 11, 20))

        today(tokenFor(Role.LEAD_TEACHER)).andExpect {
            status { isOk() }
            jsonPath("$.lessons.length()") { value(0) }
            jsonPath("$.nextLesson.slotId") { value(friday) }
            jsonPath("$.nextLesson.lessonDate") { value("2026-11-27") }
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
