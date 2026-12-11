package ar.melocoton.bookings.application

import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.LessonAlreadyClosed
import ar.melocoton.bookings.domain.MakeupEntitlementStatus
import ar.melocoton.bookings.domain.entitlementStatusOf
import ar.melocoton.jobs.application.ExtendFixedBookingWindow
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.WorkshopTime
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth

/**
 * CU-19 against the test database: closing a lesson cancels its bookings, returns the make-ups and closes the requests
 * (RF-51, RN-17, RN-08, DI-198, DI-213). The clock is fixed at Thursday 2026-11-19, 12:00 in Buenos Aires; the slot is
 * on Tuesdays at 18:00, so the lesson of 2026-12-01 is in the window. Each test is rolled back.
 */
@SpringBootTest
@Transactional
@Import(FixedClockTestConfig::class)
class CloseLessonTest(
    @Autowired private val closeLesson: CloseLesson,
    @Autowired private val extend: ExtendFixedBookingWindow,
    @Autowired private val assign: AssignFixedSlot,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2026, 12, 1)
    private val otherDate = LocalDate.of(2026, 12, 8)
    private val monthStart = LocalDate.of(2026, 3, 1)
    private val slot = fixtures.slot()
    private val otherSlot = fixtures.slot()
    private val teacher = fixtures.user("LEAD_TEACHER")

    private fun close(reason: String = "Feriado") = closeLesson.close(slot, lessonDate, reason, teacher)

    private fun bookingRow(id: Long) = jdbc.queryForMap("SELECT status, cancellation_reason FROM booking WHERE id = ?", id)

    private fun requestRow(id: Long) = jdbc.queryForMap("SELECT status, close_reason FROM makeup_request WHERE id = ?", id)

    private fun assertWorkshopClosure(bookingId: Long) =
        assertThat(bookingRow(bookingId)).containsEntry("status", "CANCELLED").containsEntry("cancellation_reason", "WORKSHOP_CLOSURE")

    private fun bookingsOf(studentId: Long, date: LocalDate) = jdbc.queryForList(
        "SELECT status FROM booking WHERE student_id = ? AND slot_id = ? AND lesson_date = ?", String::class.java, studentId, slot, date,
    )

    private fun fixedStudentBookedOn(date: LocalDate): Pair<Long, Long> {
        val student = fixtures.monthlyStudent(slot, startDate = monthStart)
        return student to fixtures.booking(student, slot, date = date)
    }

    @Test
    fun `CP14_closingCancelsEveryBookingWithWorkshopClosure`() {
        val (fixedStudent, fixed1) = fixedStudentBookedOn(lessonDate)
        val (_, fixed2) = fixedStudentBookedOn(lessonDate)
        val makeupStudent = fixtures.monthlyStudent(otherSlot, startDate = monthStart)
        val absence = fixtures.booking(makeupStudent, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 3))
        val makeup = fixtures.booking(makeupStudent, slot, type = "MAKEUP", originalBookingId = absence, date = lessonDate)
        val makeupRequest = fixtures.makeupRequest(
            makeupStudent, absence, slot, status = "APPROVED", targetDate = lessonDate, makeupBookingId = makeup,
        )
        val requester = fixtures.monthlyStudent(otherSlot, startDate = monthStart)
        val requesterAbsence = fixtures.booking(requester, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 3))
        val pending = fixtures.makeupRequest(requester, requesterAbsence, slot, targetDate = lessonDate)
        val dropInStudent = fixtures.dropInStudent()
        val dropIn = fixtures.booking(dropInStudent, slot, type = "DROP_IN", date = lessonDate)
        fixtures.monthlyFeePayment(fixedStudent, YearMonth.of(2026, 11))
        val paymentsBefore = jdbc.queryForObject("SELECT count(*) FROM payment", Int::class.java)

        val result = close()

        listOf(fixed1, fixed2, makeup, dropIn).forEach { assertWorkshopClosure(it) }
        assertThat(bookingRow(absence)).containsEntry("status", "ABSENT_RECOVERABLE")
        val entitlement = entitlementStatusOf(YearMonth.of(2026, 11), bookings.findMakeupRecords(makeupStudent), WorkshopTime.now(FixedClockTestConfig.FIXED_CLOCK))
        assertThat(entitlement).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
        assertThat(requestRow(makeupRequest)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "BOOKING_CANCELLED")
        assertThat(requestRow(pending)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "WORKSHOP_CLOSURE")
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Int::class.java)).isEqualTo(paymentsBefore)
        assertThat(listOf(result.fixedBookings, result.makeupBookings, result.dropInBookings, result.makeupRequests))
            .containsExactly(2, 1, 1, 1)
        assertThat(result.dropIns.map { it.studentId }).containsExactly(dropInStudent)
    }

    @Test
    fun `CP14_counterProposalWithThatLessonIsCancelled`() {
        val student = fixtures.monthlyStudent(otherSlot, startDate = monthStart)
        val absence = fixtures.booking(student, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 3))
        val counter = fixtures.makeupRequest(
            student, absence, otherSlot, status = "COUNTER_PROPOSED", targetDate = LocalDate.of(2026, 11, 24),
            proposedSlotId = slot, proposedDate = lessonDate, expiresAt = OffsetDateTime.parse("2026-11-22T12:00:00Z"),
        )

        val result = close()

        assertThat(requestRow(counter)).containsEntry("status", "CANCELLED").containsEntry("close_reason", "WORKSHOP_CLOSURE")
        assertThat(result.makeupRequests).isEqualTo(1)
    }

    @Test
    fun `CP14_requestTargetingAnotherDateOfTheSlotStaysOpen`() {
        val student = fixtures.monthlyStudent(otherSlot, startDate = monthStart)
        val absence = fixtures.booking(student, otherSlot, status = "ABSENT_RECOVERABLE", date = LocalDate.of(2026, 11, 3))
        val request = fixtures.makeupRequest(student, absence, slot, targetDate = otherDate)

        val result = close()

        assertThat(requestRow(request)).containsEntry("status", "PENDING")
        assertThat(result.makeupRequests).isZero()
    }

    @Test
    fun `DI198_fixedStudentWithoutGeneratedBookingGetsOneCancelled`() {
        // Assigned directly: the window job has not generated anything for this student yet.
        val student = fixtures.monthlyStudent(slot, startDate = monthStart)

        val result = close()

        assertThat(result.fixedBookings).isEqualTo(1)
        assertThat(jdbc.queryForMap(
            "SELECT status, cancellation_reason, type FROM booking WHERE student_id = ? AND lesson_date = ?", student, lessonDate,
        )).containsEntry("status", "CANCELLED").containsEntry("cancellation_reason", "WORKSHOP_CLOSURE").containsEntry("type", "FIXED")
    }

    @Test
    fun `DI198_extendingTheWindowDoesNotRecreateTheClosedDate`() {
        val (student, fixed) = fixedStudentBookedOn(lessonDate)
        close()

        extend.extend()

        assertThat(bookingsOf(student, lessonDate)).containsExactly("CANCELLED")
        assertThat(bookingRow(fixed)).containsEntry("cancellation_reason", "WORKSHOP_CLOSURE")
        assertThat(bookingsOf(student, otherDate)).containsExactly("SCHEDULED")
    }

    @Test
    fun `DI198_studentAssignedAfterClosureGetsNothingThatDate`() {
        close()
        val student = fixtures.monthlyStudent(startDate = monthStart)

        assign.assign(student, slot)

        assertThat(bookingsOf(student, lessonDate)).isEmpty()
        assertThat(bookingsOf(student, otherDate)).containsExactly("SCHEDULED")
    }

    @Test
    fun `DI213_bookingAlreadyMarkedAbsentKeepsItsMark`() {
        val student = fixtures.monthlyStudent(slot, startDate = monthStart)
        val absent = fixtures.booking(student, slot, status = "ABSENT_RECOVERABLE", date = lessonDate)

        val result = close()

        assertThat(bookingRow(absent)).containsEntry("status", "ABSENT_RECOVERABLE")
        assertThat(result.fixedBookings).isZero()
    }

    @Test
    fun `RF51_reasonIsStored`() {
        val result = close("  Feriado nacional  ")

        assertThat(result.closure.reason).isEqualTo("Feriado nacional")
        val row = jdbc.queryForMap("SELECT reason, created_by, created_at FROM lesson_closure WHERE id = ?", result.closure.id)
        assertThat(row).containsEntry("reason", "Feriado nacional").containsEntry("created_by", teacher)
        assertThat(result.closure.createdAt).isEqualTo(FixedClockTestConfig.NOW)
    }

    @Test
    fun `CU19_1b_closingTwiceIsRejectedAndChangesNothing`() {
        close()

        assertThatThrownBy { close("Otra vez") }.isInstanceOf(LessonAlreadyClosed::class.java)
    }
}
