package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.slots.domain.Slot
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth

/**
 * The booking adapter against the test database; each test is rolled back. Lesson dates are in 2001, so
 * the bulk update of [BookingRepository.markUnrecorded] cannot touch rows other tests committed.
 */
@SpringBootTest
@Transactional
class BookingRepositoryJpaTest(
    @Autowired private val bookings: BookingRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2001, 3, 8)
    private val recordedAt = Instant.parse("2001-03-08T21:30:00Z")

    private fun statusOf(id: Long) = jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, id)

    private fun booking(date: LocalDate, status: String = "SCHEDULED"): Long {
        val slot = fixtures.slot()
        val reason = if (status == "CANCELLED") "STUDENT" else null
        return fixtures.booking(fixtures.monthlyStudent(slot), slot, status = status, cancellationReason = reason, date = date)
    }

    @Test
    fun `RF49_saveWritesAttendanceRecorder`() {
        val teacher = fixtures.user("LEAD_TEACHER")
        val id = booking(lessonDate)
        val booking = checkNotNull(bookings.lockById(id))

        booking.recordAttendance(
            AttendanceMark.ABSENT, LocalTime.of(18, 0), occupancy = 0, capacity = Slot.CAPACITY,
            recordedBy = teacher, now = LocalDateTime.of(lessonDate, LocalTime.of(18, 30)), recordedAt = recordedAt,
        )
        bookings.save(booking)

        assertThat(statusOf(id)).isEqualTo("ABSENT_RECOVERABLE")
        assertThat(jdbc.queryForObject("SELECT attendance_recorded_by FROM booking WHERE id = ?", Long::class.java, id))
            .isEqualTo(teacher)
        assertThat(
            jdbc.queryForObject("SELECT attendance_recorded_at FROM booking WHERE id = ?", OffsetDateTime::class.java, id)!!.toInstant(),
        ).isEqualTo(recordedAt)
    }


    @Test
    fun `RF59_markUnrecordedOnlyScheduledUpToTheDate`() {
        val scheduledBefore = booking(lessonDate.minusDays(3))
        val scheduledOnTheDate = booking(lessonDate)
        val scheduledAfter = booking(lessonDate.plusDays(1))
        val present = booking(lessonDate, status = "PRESENT")
        val absent = booking(lessonDate, status = "ABSENT_RECOVERABLE")
        val cancelled = booking(lessonDate, status = "CANCELLED")

        val changed = bookings.markUnrecorded(lessonDate)

        assertThat(changed).isEqualTo(2)
        assertThat(listOf(scheduledBefore, scheduledOnTheDate).map(::statusOf)).containsOnly("UNRECORDED")
        assertThat(statusOf(scheduledAfter)).isEqualTo("SCHEDULED")
        assertThat(statusOf(present)).isEqualTo("PRESENT")
        assertThat(statusOf(absent)).isEqualTo("ABSENT_RECOVERABLE")
        assertThat(statusOf(cancelled)).isEqualTo("CANCELLED")
        assertThat(bookings.markUnrecorded(lessonDate)).isZero()
    }

    private fun absence(student: Long, slot: Long, date: LocalDate, status: String = "ABSENT_RECOVERABLE") =
        fixtures.booking(student, slot, status = status, date = date)

    @Test
    fun `RN01_markNotRecoverableInMonthTouchesOnlyThatMonth`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val otherStudent = fixtures.monthlyStudent(slot)
        val februaryAbsence = absence(student, slot, LocalDate.of(2001, 2, 22))
        val marchAbsences = listOf(absence(student, slot, LocalDate.of(2001, 3, 1)), absence(student, slot, LocalDate.of(2001, 3, 31)))
        val marchPresent = absence(student, slot, LocalDate.of(2001, 3, 15), status = "PRESENT")
        val aprilAbsence = absence(student, slot, LocalDate.of(2001, 4, 1))
        val otherStudentMarch = absence(otherStudent, slot, LocalDate.of(2001, 3, 8))

        val changed = bookings.markNotRecoverableInMonth(student, YearMonth.of(2001, 3))

        assertThat(changed).isEqualTo(2)
        assertThat(marchAbsences.map(::statusOf)).containsOnly("NOT_RECOVERABLE")
        assertThat(listOf(februaryAbsence, aprilAbsence, otherStudentMarch).map(::statusOf)).containsOnly("ABSENT_RECOVERABLE")
        assertThat(statusOf(marchPresent)).isEqualTo("PRESENT")
        assertThat(bookings.markNotRecoverableInMonth(student, YearMonth.of(2001, 3))).isZero()
    }

    @Test
    fun `D37_settleUnrecordedMakeupsIsIdempotent`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val otherStudent = fixtures.monthlyStudent(slot)
        val marchAbsence = absence(student, slot, LocalDate.of(2001, 3, 1))
        val otherMarchAbsence = absence(student, slot, LocalDate.of(2001, 3, 8))
        val aprilAbsence = absence(student, slot, LocalDate.of(2001, 4, 5))
        val otherStudentMarch = absence(otherStudent, slot, LocalDate.of(2001, 3, 8))
        fixtures.booking(
            student, slot, type = "MAKEUP", status = "UNRECORDED", originalBookingId = marchAbsence,
            date = LocalDate.of(2001, 4, 12),
        )

        val changed = bookings.settleUnrecordedMakeups()

        assertThat(changed).isGreaterThanOrEqualTo(2)
        assertThat(listOf(marchAbsence, otherMarchAbsence).map(::statusOf)).containsOnly("NOT_RECOVERABLE")
        assertThat(listOf(aprilAbsence, otherStudentMarch).map(::statusOf)).containsOnly("ABSENT_RECOVERABLE")
        assertThat(bookings.settleUnrecordedMakeups()).isZero()
    }

    @Test
    fun `RF18_createMakeupStoresTheOriginalAndFindMakeupRecordsReadsItsMonth`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val absenceId = absence(student, slot, LocalDate.of(2001, 3, 1))

        val makeup = bookings.createMakeup(student, fixtures.slot(), LocalDate.of(2001, 4, 12), absenceId)

        assertThat(makeup.originalBookingId).isEqualTo(absenceId)
        val record = bookings.findMakeupRecords(student).single()
        assertThat(record.bookingId).isEqualTo(makeup.id)
        assertThat(record.originalLessonDate).isEqualTo(LocalDate.of(2001, 3, 1))
        assertThat(record.entitlementMonth).isEqualTo(YearMonth.of(2001, 3))
        assertThat(bookings.findRecoverableAbsences(student).map { it.id }).containsExactly(absenceId)
        assertThat(bookings.activeLessonDates(student, LocalDate.of(2001, 3, 1), LocalDate.of(2001, 4, 30)))
            .containsExactly(LocalDate.of(2001, 4, 12))
    }

    @Test
    fun `RF63_makeupRecordsFlagTheExceptionalOnes`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val closed = fixtures.booking(student, slot, status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = LocalDate.of(2001, 3, 1))
        val absence = absence(student, slot, LocalDate.of(2001, 3, 8))
        val exceptionalMakeup = fixtures.booking(student, slot, type = "MAKEUP", originalBookingId = closed, date = LocalDate.of(2001, 4, 12))
        val ordinaryMakeup = fixtures.booking(student, slot, type = "MAKEUP", originalBookingId = absence, date = LocalDate.of(2001, 4, 19))

        val records = bookings.findMakeupRecords(student).associateBy { it.bookingId }

        assertThat(records.getValue(exceptionalMakeup).exceptional).isTrue()
        assertThat(records.getValue(ordinaryMakeup).exceptional).isFalse()
    }

    @Test
    fun `RF63_findExceptionalOriginalsReturnsOnlyClosureCancelledFixed`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val closedFixed = fixtures.booking(student, slot, status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = LocalDate.of(2001, 3, 1))
        fixtures.booking(student, slot, type = "DROP_IN", status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = LocalDate.of(2001, 3, 8))
        val absence = absence(student, slot, LocalDate.of(2001, 3, 15))
        fixtures.booking(
            student, slot, type = "MAKEUP", status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE",
            originalBookingId = absence, date = LocalDate.of(2001, 4, 12),
        )
        fixtures.booking(student, slot, status = "CANCELLED", cancellationReason = "WITHDRAWAL", date = LocalDate.of(2001, 3, 22))
        fixtures.booking(student, slot, status = "CANCELLED", cancellationReason = "STUDENT", date = LocalDate.of(2001, 3, 29))

        val found = bookings.findExceptionalOriginals(student)

        assertThat(found.map { it.id }).containsExactly(closedFixed)
    }

    @Test
    fun `RF63_settleUnrecordedMakeupsIgnoresExceptionalMakeups`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val closed = fixtures.booking(student, slot, status = "CANCELLED", cancellationReason = "WORKSHOP_CLOSURE", date = LocalDate.of(2001, 3, 1))
        val marchAbsence = absence(student, slot, LocalDate.of(2001, 3, 8))
        fixtures.booking(student, slot, type = "MAKEUP", status = "UNRECORDED", originalBookingId = closed, date = LocalDate.of(2001, 4, 12))

        bookings.settleUnrecordedMakeups()

        assertThat(statusOf(marchAbsence)).isEqualTo("ABSENT_RECOVERABLE")
    }

    // ---- iteration 7a: locking the future bookings of a student or a slot ----

    @Test
    fun `RF22_lockScheduledByStudentReturnsOnlyScheduledOfTheGivenTypes`() {
        val slot = fixtures.slot()
        val student = fixtures.monthlyStudent(slot)
        val fixed = fixtures.booking(student, slot, date = LocalDate.of(2001, 3, 5))
        fixtures.booking(student, slot, type = "DROP_IN", date = LocalDate.of(2001, 3, 12))
        fixtures.booking(student, slot, status = "PRESENT", date = LocalDate.of(2001, 3, 19))
        fixtures.booking(student, slot, status = "CANCELLED", cancellationReason = "STUDENT", date = LocalDate.of(2001, 3, 26))
        fixtures.booking(student, slot, date = LocalDate.of(2001, 2, 26))

        val locked = bookings.lockScheduledByStudent(student, LocalDate.of(2001, 3, 1), setOf(BookingType.FIXED))

        assertThat(locked.map { it.id }).containsExactly(fixed)
        assertThat(bookings.findScheduledSlotIds(student, LocalDate.of(2001, 3, 1))).containsExactly(slot)
    }

    @Test
    fun `RF06_lockScheduledBySlotReturnsTheFutureBookingsOfEveryStudentOrderedById`() {
        val slot = fixtures.slot()
        val first = fixtures.monthlyStudent(slot)
        val second = fixtures.dropInStudent()
        val firstBooking = fixtures.booking(first, slot, date = LocalDate.of(2001, 3, 5))
        val secondBooking = fixtures.booking(second, slot, type = "DROP_IN", date = LocalDate.of(2001, 3, 5))
        fixtures.booking(first, slot, date = LocalDate.of(2001, 2, 26))

        val locked = bookings.lockScheduledBySlot(slot, LocalDate.of(2001, 3, 1), setOf(BookingType.FIXED, BookingType.DROP_IN))

        assertThat(locked.map { it.id }).containsExactly(firstBooking, secondBooking)
        assertThat(bookings.findScheduledStudentIds(slot, LocalDate.of(2001, 3, 1))).containsExactlyInAnyOrder(first, second)
    }

    @Test
    fun `RF22_saveAllWritesTheCancellation`() {
        val slot = fixtures.slot()
        val id = fixtures.booking(fixtures.monthlyStudent(slot), slot, date = LocalDate.of(2001, 3, 5))
        val booking = bookings.lockScheduledBySlot(slot, LocalDate.of(2001, 3, 1), setOf(BookingType.FIXED)).single()

        booking.cancelFor(CancellationReason.SLOT_DEACTIVATED, LocalTime.of(18, 0), LocalDateTime.of(2001, 3, 1, 9, 0))
        bookings.saveAll(listOf(booking))

        assertThat(statusOf(id)).isEqualTo("CANCELLED")
        assertThat(jdbc.queryForObject("SELECT cancellation_reason FROM booking WHERE id = ?", String::class.java, id))
            .isEqualTo("SLOT_DEACTIVATED")
    }
}
