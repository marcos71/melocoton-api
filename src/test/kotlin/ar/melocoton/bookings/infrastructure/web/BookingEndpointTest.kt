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
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Recording attendance end to end against the test database (CU-18, RF-41, RF-49, CP-12, DI-49).
 * The clock is fixed at Thursday 2026-11-19, 12:00 in Buenos Aires, so the lesson of "today" is on a Thursday
 * slot: one at 12:05 has not started and one at 11:00 has. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class BookingEndpointTest(
    @Autowired private val mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired private val tokens: JwtSessionTokens,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = FixedClockTestConfig.TODAY

    private fun userOf(role: Role): Long = fixtures.user(role.name)

    private fun tokenOf(userId: Long, role: Role): String {
        val validFrom = jdbc.queryForObject("SELECT sessions_valid_from FROM app_user WHERE id = ?", Instant::class.java, userId)!!
        return tokens.issue(userId, role, validFrom, FixedClockTestConfig.NOW).value
    }

    private fun thursdaySlot(start: String, end: String): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (4, ?::time, ?::time) RETURNING id",
        Long::class.java, start, end,
    )!!

    private val notStartedSlot get() = thursdaySlot("12:05", "14:00")
    private val startedSlot get() = thursdaySlot("11:00", "13:00")

    private fun booking(
        slotId: Long,
        type: String = "FIXED",
        status: String = "SCHEDULED",
        date: LocalDate = today,
    ): Long {
        val studentId = if (type == "FIXED") fixtures.monthlyStudent(slotId) else fixtures.dropInStudent()
        return fixtures.booking(studentId, slotId, type = type, status = status, date = date)
    }

    private fun recordAs(bookingId: Any, token: String?, body: String = """{"status":"PRESENT"}""") =
        mvc.post("/api/v1/bookings/$bookingId/record-attendance") {
            token?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun record(bookingId: Any, mark: String, role: Role = Role.LEAD_TEACHER) =
        recordAs(bookingId, tokenOf(userOf(role), role), """{"status":"$mark"}""")

    private fun ResultActionsDsl.isError(status: Int, code: String) = andExpect {
        status { isEqualTo(status) }
        jsonPath("$.error.code") { value(code) }
    }

    private fun ResultActionsDsl.hasStatus(status: String) = andExpect {
        status { isOk() }
        jsonPath("$.booking.status") { value(status) }
    }

    private fun statusOf(bookingId: Long): String =
        jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, bookingId)!!

    private fun recorderOf(bookingId: Long): Pair<Long?, Instant?> = jdbc.queryForObject(
        "SELECT attendance_recorded_by, attendance_recorded_at FROM booking WHERE id = ?",
        { rs, _ -> rs.getObject(1, Long::class.javaObjectType) to rs.getTimestamp(2)?.toInstant() },
        bookingId,
    )

    // ---- recording ----

    @Test
    fun `CP12_presentBeforeStartIs409AbsentIsAccepted`() {
        val bookingId = booking(notStartedSlot)

        record(bookingId, "PRESENT").isError(409, "attendance_not_started")
        record(bookingId, "ABSENT").hasStatus("ABSENT_RECOVERABLE")

        assertThat(statusOf(bookingId)).isEqualTo("ABSENT_RECOVERABLE")
    }

    @Test
    fun `RF49_presentAfterStart`() {
        val bookingId = booking(startedSlot)

        record(bookingId, "PRESENT").andExpect {
            status { isOk() }
            jsonPath("$.booking.id") { value(bookingId) }
            jsonPath("$.booking.status") { value("PRESENT") }
            jsonPath("$.booking.type") { value("FIXED") }
        }

        assertThat(statusOf(bookingId)).isEqualTo("PRESENT")
    }

    @Test
    fun `RF49_recordsWhoAndWhen`() {
        val bookingId = booking(startedSlot)
        val teacher = userOf(Role.ASSISTANT_TEACHER)

        recordAs(bookingId, tokenOf(teacher, Role.ASSISTANT_TEACHER)).andExpect { status { isOk() } }

        val (by, at) = recorderOf(bookingId)
        assertThat(by).isEqualTo(teacher)
        assertThat(at).isEqualTo(FixedClockTestConfig.NOW)
    }

    @Test
    fun `RF49_otherDayIs409WindowClosed`() {
        val slotId = startedSlot
        val yesterday = booking(slotId, date = today.minusDays(1))
        val tomorrow = booking(slotId, date = today.plusDays(1))

        record(yesterday, "ABSENT").isError(409, "attendance_window_closed")
        record(tomorrow, "ABSENT").isError(409, "attendance_window_closed")
    }

    @Test
    fun `RF49_correctionAbsentToPresent`() {
        val bookingId = booking(startedSlot)
        val first = userOf(Role.LEAD_TEACHER)
        val second = userOf(Role.ASSISTANT_TEACHER)

        recordAs(bookingId, tokenOf(first, Role.LEAD_TEACHER), """{"status":"ABSENT"}""").hasStatus("ABSENT_RECOVERABLE")
        recordAs(bookingId, tokenOf(second, Role.ASSISTANT_TEACHER), """{"status":"PRESENT"}""").hasStatus("PRESENT")

        assertThat(statusOf(bookingId)).isEqualTo("PRESENT")
        assertThat(recorderOf(bookingId).first).isEqualTo(second)
    }

    @Test
    fun `RF49_unknownBookingIs404`() {
        record(Long.MAX_VALUE, "ABSENT").isError(404, "not_found")
    }

    @Test
    fun `RF41_assistantTeacherCanRecord`() {
        val bookingId = booking(startedSlot)

        record(bookingId, "PRESENT", Role.ASSISTANT_TEACHER).hasStatus("PRESENT")
    }

    @Test
    fun `RF49_studentGets403`() {
        val bookingId = booking(startedSlot)

        record(bookingId, "PRESENT", Role.STUDENT).isError(403, "role_not_allowed")

        assertThat(statusOf(bookingId)).isEqualTo("SCHEDULED")
    }

    @Test
    fun `RF49_withoutSessionIs401`() {
        recordAs(booking(startedSlot), token = null).isError(401, "not_authenticated")
    }

    @Test
    fun `RF49_missingStatusIs400`() {
        val bookingId = booking(startedSlot)

        recordAs(bookingId, tokenOf(userOf(Role.LEAD_TEACHER), Role.LEAD_TEACHER), body = "{}").isError(400, "validation_error")
        recordAs(bookingId, tokenOf(userOf(Role.LEAD_TEACHER), Role.LEAD_TEACHER), body = """{"status":"LATE"}""")
            .isError(400, "validation_error")
    }

    // ---- late attendance (DI-106) ----

    private fun lateAs(bookingId: Any, token: String?, body: String = """{"status":"PRESENT"}""") =
        mvc.post("/api/v1/bookings/$bookingId/late-attendance") {
            token?.let { header(HttpHeaders.AUTHORIZATION, "Bearer $it") }
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun late(bookingId: Any, mark: String, role: Role = Role.LEAD_TEACHER) =
        lateAs(bookingId, tokenOf(userOf(role), role), """{"status":"$mark"}""")

    private fun unrecorded(daysAgo: Long, status: String = "UNRECORDED") =
        booking(startedSlot, status = status, date = today.minusDays(daysAgo))

    @Test
    fun `DI106_leadTeacherRecordsLate`() {
        val bookingId = unrecorded(5)

        late(bookingId, "PRESENT").hasStatus("PRESENT")

        assertThat(statusOf(bookingId)).isEqualTo("PRESENT")
    }

    @Test
    fun `DI106_assistantTeacherRecordsLate`() {
        val bookingId = unrecorded(5)
        val teacher = userOf(Role.ASSISTANT_TEACHER)

        lateAs(bookingId, tokenOf(teacher, Role.ASSISTANT_TEACHER), """{"status":"ABSENT"}""").hasStatus("ABSENT_RECOVERABLE")

        assertThat(recorderOf(bookingId).first).isEqualTo(teacher)
    }

    @Test
    fun `DI106_studentGets403`() {
        val bookingId = unrecorded(5)

        late(bookingId, "PRESENT", Role.STUDENT).isError(403, "role_not_allowed")

        assertThat(statusOf(bookingId)).isEqualTo("UNRECORDED")
    }

    @Test
    fun `DI106_lateAttendanceValidation`() {
        val bookingId = unrecorded(5)
        val token = tokenOf(userOf(Role.LEAD_TEACHER), Role.LEAD_TEACHER)

        lateAs(bookingId, token, body = "{}").isError(400, "validation_error")
        lateAs(bookingId, token, body = """{"status":"LATE"}""").isError(400, "validation_error")
    }

    @Test
    fun `DI106_unknownBookingGets404`() {
        late(Long.MAX_VALUE, "PRESENT").isError(404, "not_found")
    }

    @Test
    fun `DI106_outsideWindowGets409`() {
        val bookingId = unrecorded(31)

        late(bookingId, "PRESENT").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("late_attendance_window_closed") }
            jsonPath("$.error.message") { value("Pasaron más de 30 días desde la clase: ya no se puede cargar la asistencia.") }
        }
    }

    // ---- make-up consequences (RF-49, D-37, DI-106) ----

    private class MakeupFixture(val makeup: Long, val original: Long, val otherAbsence: Long)

    /** A make-up of an October absence, with a second October absence that its result may also lose. */
    private fun makeupOfOctober(slotId: Long, makeupStatus: String, makeupDate: LocalDate, originalStatus: String): MakeupFixture {
        val student = fixtures.monthlyStudent(slotId)
        val original = fixtures.booking(student, slotId, status = originalStatus, date = LocalDate.of(2026, 10, 8))
        val otherAbsence = fixtures.booking(student, slotId, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 22))
        val makeup = fixtures.booking(
            student, slotId, type = "MAKEUP", status = makeupStatus, originalBookingId = original, date = makeupDate,
        )
        return MakeupFixture(makeup, original, otherAbsence)
    }

    @Test
    fun `CP06_presentInTheMakeupRecoversOneAbsenceAndLosesTheOther`() {
        val fixture = makeupOfOctober(startedSlot, "SCHEDULED", today, "ABSENT_RECOVERABLE")

        record(fixture.makeup, "PRESENT").hasStatus("PRESENT")

        assertThat(statusOf(fixture.original)).isEqualTo("MADE_UP")
        assertThat(statusOf(fixture.otherAbsence)).isEqualTo("NOT_RECOVERABLE")
    }

    @Test
    fun `RF49_absentInTheMakeupLosesTheOriginal`() {
        val fixture = makeupOfOctober(startedSlot, "SCHEDULED", today, "ABSENT_RECOVERABLE")

        record(fixture.makeup, "ABSENT").hasStatus("ABSENT")

        assertThat(statusOf(fixture.original)).isEqualTo("NOT_RECOVERABLE")
        assertThat(statusOf(fixture.otherAbsence)).isEqualTo("NOT_RECOVERABLE")
    }

    @Test
    fun `DI106_latePresentInAMakeupRecoversTheOriginal`() {
        val fixture = makeupOfOctober(startedSlot, "UNRECORDED", today.minusDays(5), "NOT_RECOVERABLE")

        late(fixture.makeup, "PRESENT").hasStatus("PRESENT")

        assertThat(statusOf(fixture.original)).isEqualTo("MADE_UP")
    }

    @Test
    fun `DI106_lateAbsentInAMakeupLosesTheOriginal`() {
        val fixture = makeupOfOctober(startedSlot, "UNRECORDED", today.minusDays(5), "ABSENT_RECOVERABLE")

        late(fixture.makeup, "ABSENT").hasStatus("ABSENT")

        assertThat(statusOf(fixture.original)).isEqualTo("NOT_RECOVERABLE")
        assertThat(statusOf(fixture.otherAbsence)).isEqualTo("NOT_RECOVERABLE")
    }

    @Test
    fun `DI106_alreadyMarkedGets409`() {
        val bookingId = unrecorded(5, status = "PRESENT")

        late(bookingId, "ABSENT").isError(409, "status_conflict")

        assertThat(statusOf(bookingId)).isEqualTo("PRESENT")
    }
}
