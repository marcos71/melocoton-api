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

/** The monthly make-up entitlements (RF-13, RN-01, DI-147). The clock is fixed at Thursday 2026-11-19, 12:00. Each test is rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class MakeupEntitlementsEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val path = "/students/me/makeup-entitlements"

    private fun monthlyStudent() = api.monthlyStudent(start = LocalDate.of(2026, 3, 1))

    @Test
    fun `DI147_showsTheCurrentMonthAndTheThreePrevious`() {
        api.get(api.studentSession(monthlyStudent()), path).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(4) }
            jsonPath("$[0].entitlementMonth") { value("2026-11") }
            jsonPath("$[1].entitlementMonth") { value("2026-10") }
            jsonPath("$[2].entitlementMonth") { value("2026-09") }
            jsonPath("$[3].entitlementMonth") { value("2026-08") }
        }
    }

    @Test
    fun `RF13_reservedWhenAMakeupIsScheduled`() {
        val slot = fixtures.slot()
        val studentId = monthlyStudent()
        val absence = fixtures.booking(studentId, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 9))
        fixtures.booking(studentId, slot, type = "MAKEUP", originalBookingId = absence, date = LocalDate.of(2026, 11, 27))

        api.get(api.studentSession(studentId), path).andExpect {
            jsonPath("$[1].entitlementMonth") { value("2026-10") }
            jsonPath("$[1].status") { value("RESERVED") }
            jsonPath("$[1].recoverableAbsences") { value(1) }
        }
    }

    @Test
    fun `RF13_consumedAfterAttending`() {
        val slot = fixtures.slot()
        val studentId = monthlyStudent()
        val attended = fixtures.booking(studentId, slot, status = "MADE_UP", date = LocalDate.of(2026, 10, 9))
        fixtures.booking(studentId, slot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, 16))
        fixtures.booking(studentId, slot, type = "MAKEUP", status = "PRESENT", originalBookingId = attended, date = LocalDate.of(2026, 11, 12))

        api.get(api.studentSession(studentId), path).andExpect {
            jsonPath("$[1].status") { value("CONSUMED") }
            jsonPath("$[1].recoverableAbsences") { value(0) }
        }
    }

    @Test
    fun `DI147_aMonthWithNoAbsencesIsAvailableWithZero`() {
        api.get(api.studentSession(monthlyStudent()), path).andExpect {
            jsonPath("$[0].status") { value("AVAILABLE") }
            jsonPath("$[0].recoverableAbsences") { value(0) }
            jsonPath("$[3].entitlementMonth") { value("2026-08") }
            jsonPath("$[3].status") { value("AVAILABLE") }
        }
    }

    @Test
    fun `DI166_aPastMonthWhoseOnlyAbsenceExpiredReadsExpired`() {
        val studentId = monthlyStudent()
        // Deadline 2026-11-18, the day before the clock; the end-of-month deadline of August is 2026-11-30.
        fixtures.booking(studentId, fixtures.slot(), status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 8, 18))

        api.get(api.studentSession(studentId), path).andExpect {
            jsonPath("$[3].entitlementMonth") { value("2026-08") }
            jsonPath("$[3].status") { value("EXPIRED") }
            jsonPath("$[3].recoverableAbsences") { value(0) }
        }
    }

    @Test
    fun `DI147_dropInStudentGetsAnEmptyList`() {
        api.get(api.studentSession(api.dropInStudent()), path).andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(0) }
        }
    }

    @Test
    fun `DI147_teacherReadsAStudentsEntitlements`() {
        val studentId = monthlyStudent()
        fixtures.booking(studentId, fixtures.slot(), status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 5))

        api.get(api.lead(), "/students/$studentId/makeup-entitlements").andExpect {
            status { isOk() }
            jsonPath("$[0].entitlementMonth") { value("2026-11") }
            jsonPath("$[0].recoverableAbsences") { value(1) }
        }
    }

    @Test
    fun `DI147_unknownStudentIs404`() {
        api.get(api.lead(), "/students/${Long.MAX_VALUE}/makeup-entitlements").andExpect {
            status { isNotFound() }
            jsonPath("$.error.code") { value("not_found") }
        }
    }
}
