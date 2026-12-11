package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.payments.infrastructure.web.PaymentApi
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate

/** The student's calendar (CU-06, RF-12). The clock is fixed at Thursday 2026-11-19, 12:00. Each test is rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class CalendarEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures

    @Test
    fun `RF12_calendarShowsTheMonthWithEffectiveStatuses`() {
        val slot = fixtures.slot()
        val studentId = api.monthlyStudent()
        val october = fixtures.booking(studentId, slot, status = "PRESENT", date = LocalDate.of(2026, 10, 29))
        val closed = fixtures.booking(studentId, slot, date = LocalDate.of(2026, 11, 12))
        val absence = fixtures.booking(studentId, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 5))
        val upcoming = fixtures.booking(studentId, slot, date = LocalDate.of(2026, 11, 26))
        val makeup = fixtures.booking(studentId, slot, type = "MAKEUP", originalBookingId = absence, date = LocalDate.of(2026, 11, 27))

        api.get(api.studentSession(studentId), "/students/me/calendar?month=2026-11").andExpect {
            status { isOk() }
            jsonPath("$.bookings.length()") { value(4) }
            jsonPath("$.bookings[0].id") { value(absence) }
            jsonPath("$.bookings[0].status") { value("ABSENT_RECOVERABLE") }
            jsonPath("$.bookings[0].requestDeadline") { value("2027-02-05") }
            jsonPath("$.bookings[0].startTime") { value("18:00") }
            jsonPath("$.bookings[1].id") { value(closed) }
            jsonPath("$.bookings[1].status") { value("UNRECORDED") }
            jsonPath("$.bookings[1].requestDeadline") { doesNotExist() }
            jsonPath("$.bookings[2].id") { value(upcoming) }
            jsonPath("$.bookings[2].status") { value("SCHEDULED") }
            jsonPath("$.bookings[3].id") { value(makeup) }
            jsonPath("$.bookings[3].type") { value("MAKEUP") }
            jsonPath("$.bookings[3].originalBookingId") { value(absence) }
            jsonPath("$.bookings[3].originalLessonDate") { value("2026-11-05") }
        }
        api.get(api.studentSession(studentId), "/students/me/calendar?month=2026-10").andExpect {
            jsonPath("$.bookings.length()") { value(1) }
            jsonPath("$.bookings[0].id") { value(october) }
            jsonPath("$.bookings[0].status") { value("PRESENT") }
        }
    }

    @Test
    fun `RF51_closedLessonShowsTheTeachersReason`() {
        val slot = fixtures.slot()
        val studentId = api.monthlyStudent()
        val date = LocalDate.of(2026, 11, 24)
        val earlier = fixtures.booking(studentId, slot, status = "CANCELLED", cancellationReason = "STUDENT", date = date)
        val closed = fixtures.booking(studentId, slot, status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = date)
        fixtures.lessonClosure(slot, date, reason = "Corte de luz")

        api.get(api.studentSession(studentId), "/students/me/calendar?month=2026-11").andExpect {
            status { isOk() }
            jsonPath("$.bookings.length()") { value(2) }
            jsonPath("$.bookings[0].id") { value(earlier) }
            jsonPath("$.bookings[0].closureReason") { value(null) }
            jsonPath("$.bookings[1].id") { value(closed) }
            jsonPath("$.bookings[1].cancellationReason") { value("WORKSHOP_CLOSURE") }
            jsonPath("$.bookings[1].closureReason") { value("Corte de luz") }
        }
    }

    @Test
    fun `CP05_anAbsenceOverThreeMonthsReadsNotRecoverable`() {
        val slot = fixtures.slot()
        val studentId = api.monthlyStudent(start = LocalDate.of(2026, 3, 1))
        fixtures.booking(studentId, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 8, 14))

        api.get(api.studentSession(studentId), "/students/me/calendar?month=2026-08").andExpect {
            status { isOk() }
            jsonPath("$.bookings[0].status") { value("NOT_RECOVERABLE") }
            jsonPath("$.bookings[0].requestDeadline") { doesNotExist() }
        }
    }

    @Test
    fun `D37_anUnrecordedMakeupBeforeTheJobReadsTheOriginalNotRecoverable`() {
        val slot = fixtures.slot()
        val studentId = api.monthlyStudent(start = LocalDate.of(2026, 3, 1))
        val original = fixtures.booking(studentId, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 9))
        val makeup = fixtures.booking(studentId, slot, type = "MAKEUP", originalBookingId = original, date = LocalDate.of(2026, 10, 30))

        api.get(api.studentSession(studentId), "/students/me/calendar?month=2026-10").andExpect {
            status { isOk() }
            jsonPath("$.bookings[0].id") { value(original) }
            jsonPath("$.bookings[0].status") { value("NOT_RECOVERABLE") }
            jsonPath("$.bookings[1].id") { value(makeup) }
            jsonPath("$.bookings[1].status") { value("UNRECORDED") }
        }
    }

    @Test
    fun `RF12_teacherSeesTheStudentsCalendar`() {
        val studentId = api.monthlyStudent()
        val booking = fixtures.booking(studentId, fixtures.slot(), date = LocalDate.of(2026, 11, 26))

        api.get(api.lead(), "/students/$studentId/calendar?month=2026-11").andExpect {
            status { isOk() }
            jsonPath("$.bookings[0].id") { value(booking) }
        }
        api.get(api.lead(), "/students/${Long.MAX_VALUE}/calendar?month=2026-11").andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("not_found") }
        }
    }

    @Test
    fun `RF12_invalidMonthIs400`() {
        val session = api.studentSession(api.monthlyStudent())

        listOf("/students/me/calendar?month=2026-13", "/students/me/calendar?month=november", "/students/me/calendar").forEach {
            api.get(session, it).andExpect {
                status { isBadRequest() }
                jsonPath("$.error.code") { value("validation_error") }
            }
        }
    }
}
