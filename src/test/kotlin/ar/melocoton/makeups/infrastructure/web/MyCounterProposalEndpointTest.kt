package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.bookings.domain.RollingWindow
import ar.melocoton.payments.infrastructure.web.PaymentApi
import org.assertj.core.api.Assertions.assertThat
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
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * The student answering the teacher's counter-proposal, and listing their own requests (CU-08 3c, RF-44, DI-142,
 * DI-144, DI-148). The clock is fixed at Thursday 2026-11-19, 12:00 in Buenos Aires. Each test is rolled back.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@Import(FixedClockTestConfig::class)
class MyCounterProposalEndpointTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
) {
    private val api = PaymentApi(mvc, jdbc, json, tokens)
    private val fixtures = api.fixtures
    private val absenceSlot = fixtures.slot()
    private val fridaySlot = slotOn(dayOfWeek = 5)
    private val friday = LocalDate.of(2026, 11, 20)
    private val now = OffsetDateTime.ofInstant(FixedClockTestConfig.NOW, ZoneOffset.UTC)
    private var absenceDay = 29

    private fun slotOn(dayOfWeek: Int): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time, active) VALUES (?, '18:00', '20:00', true) RETURNING id",
        Long::class.java, dayOfWeek,
    )!!

    private fun absence(studentId: Long) =
        fixtures.booking(studentId, absenceSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 10, absenceDay--))

    private fun counterProposal(
        studentId: Long = api.monthlyStudent(),
        status: String = "COUNTER_PROPOSED",
        expiresAt: OffsetDateTime = now.plusHours(24),
        createdAt: OffsetDateTime = now,
    ): Long = fixtures.makeupRequest(
        studentId, absence(studentId), fridaySlot,
        status = status, targetDate = friday, proposedSlotId = fridaySlot, proposedDate = friday,
        expiresAt = expiresAt, createdAt = createdAt,
    )

    private fun storedRequest(request: Long) =
        jdbc.queryForMap("SELECT status, close_reason, makeup_booking_id FROM makeup_request WHERE id = ?", request)

    private fun occupancy() = jdbc.queryForObject(
        "SELECT count(*) FROM booking WHERE slot_id = ? AND lesson_date = ? AND status IN ('SCHEDULED', 'PRESENT')",
        Int::class.java, fridaySlot, friday,
    )!!

    private fun makeupRows(studentId: Long) =
        jdbc.queryForObject("SELECT count(*) FROM booking WHERE student_id = ? AND type = 'MAKEUP'", Int::class.java, studentId)!!

    @Test
    fun `RF44_acceptingWithAPlaceApprovesAndBooks`() {
        val studentId = api.monthlyStudent()
        val request = counterProposal(studentId)

        val body = api.jsonOf(
            api.post(api.studentSession(studentId), "/students/me/makeup-requests/$request/accept").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("APPROVED") }
            },
        )

        val booking = jdbc.queryForMap("SELECT type, status, lesson_date FROM booking WHERE id = ?", body["makeupBookingId"].asLong())
        assertThat(booking["type"]).isEqualTo("MAKEUP")
        assertThat(booking["status"]).isEqualTo("SCHEDULED")
        assertThat(booking["lesson_date"].toString()).isEqualTo(friday.toString())
    }

    @Test
    fun `CP10_DI142_acceptingWhenTheLessonFilledBooksAboveCapacity`() {
        val studentId = api.monthlyStudent()
        val request = counterProposal(studentId)
        repeat(12) { fixtures.booking(api.monthlyStudent(), fridaySlot, date = friday) }

        val body = api.jsonOf(
            api.post(api.studentSession(studentId), "/students/me/makeup-requests/$request/accept").andExpect {
                status { isOk() }
                jsonPath("$.status") { value("APPROVED") }
            },
        )

        assertThat(occupancy()).isEqualTo(13)
        val status = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, body["makeupBookingId"].asLong())
        assertThat(status).isEqualTo("SCHEDULED")
    }

    @Test
    fun `DI142_acceptingWhenTheSlotWasDeactivatedCancelsWithoutBooking`() {
        val studentId = api.monthlyStudent()
        val request = counterProposal(studentId)
        jdbc.update("UPDATE slot SET active = false WHERE id = ?", fridaySlot)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests/$request/accept").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.closeReason") { value("TARGET_UNAVAILABLE") }
            jsonPath("$.makeupBookingId") { doesNotExist() }
        }

        assertThat(storedRequest(request)["makeup_booking_id"]).isNull()
        assertThat(makeupRows(studentId)).isZero()
    }

    @Test
    fun `DI142_acceptingWhenTheStudentHasAnotherClassThatDayCancels`() {
        val studentId = api.monthlyStudent()
        val request = counterProposal(studentId)
        fixtures.booking(studentId, slotOn(dayOfWeek = 5), date = friday)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests/$request/accept").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.closeReason") { value("TARGET_UNAVAILABLE") }
        }

        assertThat(makeupRows(studentId)).isZero()
    }

    @Test
    fun `DI165_acceptingWhenTheProposedDayWillHaveAFixedLessonClosesAsTargetUnavailable`() {
        val studentId = api.monthlyStudent()
        // A Wednesday after the end of the rolling window (2027-01-31), proposed while the student's fixed slot is on Tuesdays.
        val wednesdaySlot = slotOn(dayOfWeek = 3)
        val wednesday = RollingWindow.endDate(FixedClockTestConfig.TODAY, 60).plusDays(3)
        val request = fixtures.makeupRequest(
            studentId, absence(studentId), wednesdaySlot,
            status = "COUNTER_PROPOSED", targetDate = friday, proposedSlotId = wednesdaySlot, proposedDate = wednesday,
            expiresAt = now.plusHours(24), createdAt = now,
        )
        // The lead teacher then moves the student's fixed slot to Wednesdays.
        jdbc.update("UPDATE student SET fixed_slot_id = ? WHERE user_id = ?", wednesdaySlot, studentId)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests/$request/accept").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("CANCELLED") }
            jsonPath("$.closeReason") { value("TARGET_UNAVAILABLE") }
            jsonPath("$.makeupBookingId") { doesNotExist() }
        }

        assertThat(makeupRows(studentId)).isZero()
    }

    @Test
    fun `RF44_rejectingLeavesItRejected`() {
        val studentId = api.monthlyStudent()
        val request = counterProposal(studentId)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests/$request/reject").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("REJECTED") }
        }

        assertThat(storedRequest(request)["status"]).isEqualTo("REJECTED")
        assertThat(makeupRows(studentId)).isZero()
    }

    @Test
    fun `DI144_anotherStudentGets403`() {
        val request = counterProposal()
        val stranger = api.studentSession(api.monthlyStudent())

        api.post(stranger, "/students/me/makeup-requests/$request/accept").andExpect {
            status { isForbidden() }
            jsonPath("$.error.code") { value("request_not_owned") }
        }
        api.post(stranger, "/students/me/makeup-requests/$request/reject").andExpect { status { isForbidden() } }

        assertThat(storedRequest(request)["status"]).isEqualTo("COUNTER_PROPOSED")
    }

    @Test
    fun `CP09_acceptingAnExpiredCounterProposalIs409`() {
        val studentId = api.monthlyStudent()
        val request = counterProposal(studentId, expiresAt = now.minusHours(1))

        api.post(api.studentSession(studentId), "/students/me/makeup-requests/$request/accept").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("counter_proposal_expired") }
        }

        assertThat(makeupRows(studentId)).isZero()
    }

    @Test
    fun `RF44_acceptingAPendingRequestIs409`() {
        val studentId = api.monthlyStudent()
        val request = fixtures.makeupRequest(studentId, absence(studentId), fridaySlot, targetDate = friday)

        api.post(api.studentSession(studentId), "/students/me/makeup-requests/$request/accept").andExpect {
            status { isConflict() }
            jsonPath("$.error.code") { value("status_conflict") }
        }
    }

    @Test
    fun `DI148_myRequestsNewestFirstWithEffectiveStatus`() {
        val studentId = api.monthlyStudent()
        val older = counterProposal(studentId, status = "REJECTED", createdAt = now.minusDays(3))
        val newer = counterProposal(studentId, expiresAt = now.minusHours(1), createdAt = now.minusDays(1))
        counterProposal() // another student's

        api.get(api.studentSession(studentId), "/students/me/makeup-requests").andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0].id") { value(newer) }
            jsonPath("$[0].status") { value("CANCELLED") }
            jsonPath("$[0].closeReason") { value("EXPIRED") }
            jsonPath("$[1].id") { value(older) }
            jsonPath("$[1].status") { value("REJECTED") }
        }
    }
}
