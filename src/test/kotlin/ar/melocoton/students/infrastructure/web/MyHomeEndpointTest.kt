package ar.melocoton.students.infrastructure.web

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

/**
 * The student's own home and profile (CU-21, RF-55, DI-203, DI-221 to DI-223). The clock is fixed at Thursday
 * 2026-11-19, 12:00 in Buenos Aires; the fixture slot is on Tuesdays at 18:00. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class MyHomeEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val home = "/students/me/home"
    private val profile = "/students/me"
    private val firstTuesday = LocalDate.of(2026, 12, 1)
    private val secondTuesday = LocalDate.of(2026, 12, 8)

    @Test
    fun `RF55_homeShowsTheEarliestScheduledLesson`() {
        val slot = fixtures.slot()
        val student = fixtures.dropInStudent()
        fixtures.booking(student, slot, type = "DROP_IN", status = "CANCELLED", date = LocalDate.of(2026, 11, 24), cancellationReason = "STUDENT")
        fixtures.booking(student, slot, type = "DROP_IN", date = secondTuesday)
        fixtures.booking(student, slot, type = "DROP_IN", date = firstTuesday)

        api.get(api.studentSession(student), home).andExpect {
            status { isOk() }
            jsonPath("$.nextLesson.lessonDate") { value("2026-12-01") }
            jsonPath("$.nextLesson.startTime") { value("18:00") }
            jsonPath("$.nextLesson.endTime") { value("20:00") }
            jsonPath("$.nextLesson.type") { value("DROP_IN") }
        }
    }

    @Test
    fun `RF55_aLessonThatHasStartedIsNotTheNextOne`() {
        val student = fixtures.dropInStudent()
        val morningSlot = jdbc.queryForObject(
            "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (4, '09:00', '11:00') RETURNING id", Long::class.java,
        )!!
        fixtures.booking(student, morningSlot, type = "DROP_IN", date = LocalDate.of(2026, 11, 19))
        fixtures.booking(student, fixtures.slot(), type = "DROP_IN", date = firstTuesday)

        api.get(api.studentSession(student), home).andExpect {
            status { isOk() }
            jsonPath("$.nextLesson.lessonDate") { value("2026-12-01") }
        }
    }

    @Test
    fun `RF55_aLessonLaterTodayIsTheNextOne`() {
        val student = fixtures.dropInStudent()
        val eveningSlot = jdbc.queryForObject(
            "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (4, '18:00', '20:00') RETURNING id", Long::class.java,
        )!!
        fixtures.booking(student, eveningSlot, type = "DROP_IN", date = LocalDate.of(2026, 11, 19))
        fixtures.booking(student, fixtures.slot(), type = "DROP_IN", date = firstTuesday)

        api.get(api.studentSession(student), home).andExpect {
            status { isOk() }
            jsonPath("$.nextLesson.lessonDate") { value("2026-11-19") }
        }
    }

    @Test
    fun `CU21_2a_withoutLessonsTheNextLessonIsNull`() {
        api.get(api.studentSession(fixtures.dropInStudent()), home).andExpect {
            status { isOk() }
            jsonPath("$.nextLesson") { doesNotExist() }
        }
    }

    @Test
    fun `DI199_aClosedLessonIsNotTheNextLesson`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slotId = slot, startDate = firstTuesday)
        fixtures.booking(student, slot, date = firstTuesday)
        fixtures.booking(student, slot, date = secondTuesday)
        api.post(api.lead(), "/slots/$slot/lessons/$firstTuesday/close", mapOf("reason" to "Feriado")).andExpect { status { isOk() } }

        api.get(api.studentSession(student), home).andExpect {
            status { isOk() }
            jsonPath("$.nextLesson.lessonDate") { value("2026-12-08") }
        }
    }

    @Test
    fun `RF55_pieceCountsAreByStatusWithoutVoidedOnes`() {
        val student = fixtures.dropInStudent()
        repeat(2) { fixtures.piece(student) }
        fixtures.piece(student, status = "GLAZED")
        fixtures.piece(student, status = "FINISHED")
        val voided = fixtures.piece(student, status = "BISQUE_FIRED")
        jdbc.update("UPDATE piece SET voided_at = now(), voided_by = ?, void_reason = 'Rota' WHERE id = ?", student, voided)
        fixtures.piece(fixtures.dropInStudent(), status = "GLAZED")

        api.get(api.studentSession(student), home).andExpect {
            status { isOk() }
            jsonPath("$.pieceCounts.length()") { value(4) }
            jsonPath("$.pieceCounts[0].status") { value("IN_PROGRESS") }
            jsonPath("$.pieceCounts[0].count") { value(2) }
            jsonPath("$.pieceCounts[1].status") { value("BISQUE_FIRED") }
            jsonPath("$.pieceCounts[1].count") { value(0) }
            jsonPath("$.pieceCounts[2].status") { value("GLAZED") }
            jsonPath("$.pieceCounts[2].count") { value(1) }
            jsonPath("$.pieceCounts[3].status") { value("FINISHED") }
            jsonPath("$.pieceCounts[3].count") { value(1) }
        }
    }

    @Test
    fun `RF55_homeShowsTheStandingWithOwedMonths`() {
        val inArrears = api.monthlyStudent(start = LocalDate.of(2026, 9, 1))
        api.record(api.lead(), api.monthlyFee(inArrears, "2026-10")).andExpect { status { isCreated() } }

        api.get(api.studentSession(inArrears), home).andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { value("IN_ARREARS") }
            jsonPath("$.owedMonths.length()") { value(2) }
            jsonPath("$.owedMonths[0]") { value("2026-09") }
            jsonPath("$.owedMonths[1]") { value("2026-11") }
        }
    }

    @Test
    fun `DI174_aDropInWhoWasNeverMonthlyHasNoStanding`() {
        api.get(api.studentSession(api.dropInStudent()), home).andExpect {
            status { isOk() }
            jsonPath("$.paymentStanding") { doesNotExist() }
            jsonPath("$.owedMonths.length()") { value(0) }
        }
    }

    @Test
    fun `CU21_profileShowsTheStudentsOwnData`() {
        val student = fixtures.monthlyStudent(slotId = fixtures.slot())

        api.get(api.studentSession(student), profile).andExpect {
            status { isOk() }
            jsonPath("$.name") { value("Test") }
            jsonPath("$.email") { isString() }
            jsonPath("$.phone") { value("1100000000") }
            jsonPath("$.enrollmentType") { value("MONTHLY") }
            jsonPath("$.fixedSlot.dayOfWeek") { value(2) }
            jsonPath("$.fixedSlot.startTime") { value("18:00") }
            jsonPath("$.upcomingLessons") { doesNotExist() }
            jsonPath("$.paymentStanding") { doesNotExist() }
        }
    }

    @Test
    fun `CU21_aDropInProfileHasNoFixedSlot`() {
        api.get(api.studentSession(fixtures.dropInStudent()), profile).andExpect {
            status { isOk() }
            jsonPath("$.enrollmentType") { value("DROP_IN") }
            jsonPath("$.fixedSlot") { doesNotExist() }
        }
    }

    @Test
    fun `RF55_onlyAStudentReadsHomeAndProfile`() {
        api.get(api.lead(), profile).andExpect { status { isForbidden() } }
        api.get(api.lead(), home).andExpect { status { isForbidden() } }
        api.get(null, home).andExpect { status { isUnauthorized() } }
    }
}
