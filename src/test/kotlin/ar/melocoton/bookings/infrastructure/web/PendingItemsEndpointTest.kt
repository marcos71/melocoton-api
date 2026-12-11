package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.Role
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

/**
 * GET /api/v1/pending-items end to end against the test database (DI-94, D-29). The clock is fixed at
 * Thursday 2026-11-19, 12:00 in Buenos Aires. Each test is rolled back. Other tests may leave committed
 * bookings behind, so the tests narrow by their own booking.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class PendingItemsEndpointTest(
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
        val validFrom = jdbc.queryForObject("SELECT sessions_valid_from FROM app_user WHERE id = ?", Instant::class.java, id)!!
        return tokens.issue(id, role, validFrom, FixedClockTestConfig.NOW).value
    }

    private fun pendingItems(token: String?) = mvc.get("/api/v1/pending-items") {
        token?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
    }

    private fun unrecordedYesterday(): Long {
        val slotId = jdbc.queryForObject(
            "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (3, '18:00', '20:00') RETURNING id", Long::class.java,
        )!!
        val studentId = fixtures.monthlyStudent(slotId)
        return fixtures.booking(studentId, slotId, status = "UNRECORDED", date = FixedClockTestConfig.TODAY.minusDays(1))
    }

    private fun itemOf(body: String, bookingId: Long): JsonNode =
        json.readTree(body)["unrecordedBookings"]["items"].values().single { it["bookingId"].asLong() == bookingId }

    @ParameterizedTest
    @EnumSource(Role::class, names = ["LEAD_TEACHER", "ASSISTANT_TEACHER"])
    fun `DI94_bothTeachersGetPendingItems`(role: Role) {
        val bookingId = unrecordedYesterday()

        val body = pendingItems(tokenFor(role)).andExpect { status { isOk() } }.andReturn().response.contentAsString

        val tree = json.readTree(body)
        assertThat(tree.propertyNames()).containsExactlyInAnyOrder("total", "unrecordedBookings", "makeupRequests", "withdrawalRequests")
        assertThat(tree["total"].asInt())
            .isEqualTo(
                tree["unrecordedBookings"]["count"].asInt() + tree["makeupRequests"]["count"].asInt() + tree["withdrawalRequests"]["count"].asInt(),
            )
        assertThat(tree["unrecordedBookings"].propertyNames()).containsExactlyInAnyOrder("count", "items")
        val item = itemOf(body, bookingId)
        assertThat(item.propertyNames()).containsExactlyInAnyOrder(
            "bookingId", "lessonDate", "slotId", "startTime", "endTime", "student",
        )
        assertThat(item["lessonDate"].asString()).isEqualTo("2026-11-18")
        assertThat(item["startTime"].asString()).isEqualTo("18:00")
        assertThat(item["student"].propertyNames()).containsExactlyInAnyOrder("id", "name", "phone")
        assertThat(item["student"]["phone"].asString()).isEqualTo("1100000000")
    }

    @Test
    fun `RF63_requestViewsMarkTheExceptionalOriginal`() {
        val slotId = jdbc.queryForObject(
            "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (3, '18:00', '20:00') RETURNING id", Long::class.java,
        )!!
        val closedStudent = fixtures.monthlyStudent(slotId)
        val closed = fixtures.booking(
            closedStudent, slotId, status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = FixedClockTestConfig.TODAY.minusDays(1),
        )
        val closedRequest = fixtures.makeupRequest(closedStudent, closed, slotId, targetDate = FixedClockTestConfig.TODAY.plusDays(7))
        val absentStudent = fixtures.monthlyStudent(slotId)
        val absence = fixtures.booking(
            absentStudent, slotId, status = "ABSENT_RECOVERABLE", date = FixedClockTestConfig.TODAY.minusDays(8),
        )
        val absenceRequest = fixtures.makeupRequest(absentStudent, absence, slotId, targetDate = FixedClockTestConfig.TODAY.plusDays(7))

        val body = pendingItems(tokenFor(Role.LEAD_TEACHER)).andExpect { status { isOk() } }.andReturn().response.contentAsString

        val items = json.readTree(body)["makeupRequests"]["items"].values().associateBy { it["id"].asLong() }
        assertThat(items.getValue(closedRequest)["original"]["kind"].asString()).isEqualTo("EXCEPTIONAL")
        assertThat(items.getValue(absenceRequest)["original"]["kind"].asString()).isEqualTo("ABSENCE")
    }

    @Test
    fun `DI94_studentGets403`() {
        pendingItems(tokenFor(Role.STUDENT)).andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("role_not_allowed") }
        }
    }

    @Test
    fun `DI94_withoutTokenIs401`() {
        pendingItems(null).andExpect { status { isUnauthorized() } }
    }

    private fun withdrawalRequest(studentId: Long, createdAt: String): Long = jdbc.queryForObject(
        """INSERT INTO withdrawal_request (student_id, status, created_by, created_at, reason)
           VALUES (?, 'PENDING', ?, ?::timestamptz, 'Me mudo') RETURNING id""",
        Long::class.javaObjectType, studentId, studentId, createdAt,
    )!!

    private fun withdrawalItems(body: String): List<JsonNode> = json.readTree(body)["withdrawalRequests"]["items"].values().toList()

    @Test
    fun `DI96_withdrawalRequestsOldestFirstForTheLeadTeacherOnly`() {
        val newer = fixtures.monthlyStudent()
        val older = fixtures.monthlyStudent()
        val newerRequest = withdrawalRequest(newer, "2026-11-18T15:00:00Z")
        val olderRequest = withdrawalRequest(older, "2026-11-10T15:00:00Z")

        val body = pendingItems(tokenFor(Role.LEAD_TEACHER)).andExpect { status { isOk() } }.andReturn().response.contentAsString

        val ids = withdrawalItems(body).map { it["id"].asLong() }
        assertThat(ids).contains(olderRequest, newerRequest)
        assertThat(ids.indexOf(olderRequest)).isLessThan(ids.indexOf(newerRequest))
        val item = withdrawalItems(body).single { it["id"].asLong() == olderRequest }
        assertThat(item["studentId"].asLong()).isEqualTo(older)
        assertThat(item["reason"].asString()).isEqualTo("Me mudo")
        assertThat(json.readTree(body)["withdrawalRequests"]["count"].asInt()).isEqualTo(ids.size)
    }

    @Test
    fun `DI96_assistantTeacherSeesNoWithdrawals`() {
        withdrawalRequest(fixtures.monthlyStudent(), "2026-11-18T15:00:00Z")

        val body = pendingItems(tokenFor(Role.ASSISTANT_TEACHER)).andExpect { status { isOk() } }.andReturn().response.contentAsString

        assertThat(withdrawalItems(body)).isEmpty()
        assertThat(json.readTree(body)["withdrawalRequests"]["count"].asInt()).isZero()
    }
}
