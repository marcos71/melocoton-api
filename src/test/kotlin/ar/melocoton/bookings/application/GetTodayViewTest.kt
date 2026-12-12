package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.application.port.TodayLesson
import ar.melocoton.bookings.application.port.TodayQueries
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.LessonPhase
import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.pieces.domain.PendingAction
import ar.melocoton.pieces.domain.PieceStatus
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.Role
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * The Hoy read against the test database with explicit clocks; each test is rolled back. Today is Thursday
 * 2026-11-19. Other tests may leave committed slots behind, so the tests narrow by their own slot, and
 * those about "no lessons today" deactivate every slot inside their own transaction.
 */
@SpringBootTest
@Transactional
class GetTodayViewTest(
    @Autowired private val slots: SlotRepository,
    @Autowired private val queries: TodayQueries,
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val students: StudentRepository,
    @Autowired private val payments: PaymentQueries,
    @Autowired private val settings: SettingsRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2026, 11, 19)
    private val thursday = 4

    private fun useCaseAt(time: String): GetTodayView {
        val instant = LocalDateTime.parse("${today}T$time").atZone(WorkshopTime.ZONE).toInstant()
        return GetTodayView(slots, queries, closures, payments, settings, Clock.fixed(instant, ZoneOffset.UTC))
    }

    private fun slot(day: Int = thursday, start: String = "18:00", end: String = "20:00"): Long = jdbc.queryForObject(
        "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (?, ?::time, ?::time) RETURNING id",
        Long::class.java, day, start, end,
    )!!

    private fun deactivateEverySlot() {
        jdbc.update("UPDATE slot SET active = false")
    }

    private fun named(userId: Long, name: String): Long {
        jdbc.update("UPDATE app_user SET name = ? WHERE id = ?", name, userId)
        return userId
    }

    private fun fixedStudent(name: String, slotId: Long) = named(fixtures.monthlyStudent(slotId), name)

    private fun dropInStudent(name: String) = named(fixtures.dropInStudent(), name)

    private fun book(studentId: Long, slotId: Long, type: String = "FIXED", status: String = "SCHEDULED"): Long =
        fixtures.booking(
            studentId, slotId, type = type, status = status, date = today,
            cancellationReason = if (status == "CANCELLED") "STUDENT" else null,
        )

    private fun lesson(time: String, slotId: Long): TodayLesson = useCaseAt(time).view(Role.LEAD_TEACHER).lessons.single { it.slotId == slotId }

    @Test
    fun `RF41_lessonsOfTodayWithBookingsByType`() {
        val slotId = slot()
        book(fixedStudent("Carla", slotId), slotId)
        book(dropInStudent("ana"), slotId, type = "DROP_IN")
        book(dropInStudent("Beto"), slotId, type = "DROP_IN", status = "CANCELLED")

        val lesson = lesson("12:00", slotId)

        assertThat(lesson.bookings.map { it.student.name }).containsExactly("ana", "Carla")
        assertThat(lesson.bookings.map { it.type }).containsExactly(BookingType.DROP_IN, BookingType.FIXED)
        assertThat(lesson.expectedCount).isEqualTo(2)
        assertThat(lesson.occupancy).isEqualTo(2)
        assertThat(lesson.capacity).isEqualTo(12)
        assertThat(lesson.overbooked).isFalse()
        assertThat(lesson.bookings.first().student.phone).isEqualTo("1100000000")
    }

    @Test
    fun `RF41_everyActiveSlotOfTodayIsListedByStartTimeEvenWithoutBookings`() {
        val evening = slot(start = "18:00", end = "20:00")
        val morning = slot(start = "08:00", end = "10:00")
        slot(day = 2)

        val ids = useCaseAt("12:00").view(Role.LEAD_TEACHER).lessons.map { it.slotId }.filter { it == evening || it == morning }

        assertThat(ids).containsExactly(morning, evening)
    }

    @Test
    fun `RF41_pendingAttendanceCount`() {
        val slotId = slot(start = "11:00", end = "13:00")
        val first = book(fixedStudent("Ana", slotId), slotId)
        book(fixedStudent("Beto", slotId), slotId)
        book(fixedStudent("Carla", slotId), slotId)
        jdbc.update("UPDATE booking SET status = 'PRESENT' WHERE id = ?", first)

        val lesson = lesson("12:00", slotId)

        assertThat(lesson.expectedCount).isEqualTo(3)
        assertThat(lesson.pendingAttendanceCount).isEqualTo(2)
    }

    @Test
    fun `RF42_activePiecesWithPendingAction`() {
        val slotId = slot()
        val studentId = fixedStudent("Ana", slotId)
        book(studentId, slotId)
        val inProgress = fixtures.piece(studentId, "IN_PROGRESS")
        val glazed = fixtures.piece(studentId, "GLAZED")
        fixtures.piece(studentId, "FINISHED")
        val voided = fixtures.piece(studentId, "BISQUE_FIRED")
        jdbc.update(
            "UPDATE piece SET voided_at = now(), voided_by = ?, void_reason = 'Mistake' WHERE id = ?", studentId, voided,
        )

        val pieces = lesson("12:00", slotId).bookings.single().pieces

        assertThat(pieces.map { it.id }).containsExactly(inProgress, glazed)
        assertThat(pieces.map { it.pendingAction }).containsExactly(PendingAction.BISQUE_FIRING, PendingAction.FINAL_FIRING)
        assertThat(pieces.map { it.advanceTo }).containsExactly(PieceStatus.BISQUE_FIRED, PieceStatus.FINISHED)
    }

    @Test
    fun `RN11_dropInWithoutPaymentIsNotPrepaid_withPaymentIsPrepaid`() {
        val slotId = slot()
        val unpaid = dropInStudent("Ana")
        val paid = dropInStudent("Beto")
        val fixed = fixedStudent("Carla", slotId)
        book(unpaid, slotId, type = "DROP_IN")
        val paidBooking = book(paid, slotId, type = "DROP_IN")
        book(fixed, slotId)
        val teacher = fixtures.user("LEAD_TEACHER")
        jdbc.update(
            """INSERT INTO payment (student_id, concept, booking_id, amount, paid_on, method, recorded_by, recorded_at)
               VALUES (?, 'DROP_IN_CLASS', ?, 8000, ?, 'CASH', ?, now())""",
            paid, paidBooking, today, teacher,
        )

        val byName = lesson("12:00", slotId).bookings.associateBy { it.student.name }

        assertThat(byName.getValue("Ana").prepaymentStatus).isEqualTo(PrepaymentStatus.NOT_PREPAID)
        assertThat(byName.getValue("Beto").prepaymentStatus).isEqualTo(PrepaymentStatus.PREPAID)
        assertThat(byName.getValue("Carla").prepaymentStatus).isNull()
    }

    @Test
    fun `RN21_afterTwentyThreeFiftyNineScheduledReadsUnrecorded`() {
        val slotId = slot()
        book(fixedStudent("Ana", slotId), slotId)

        val lesson = lesson("23:59:30", slotId)

        val booking = lesson.bookings.single()
        assertThat(booking.status).isEqualTo(BookingStatus.UNRECORDED)
        assertThat(booking.allowedMarks).isEmpty()
        assertThat(lesson.occupancy).isZero()
        assertThat(lesson.pendingAttendanceCount).isZero()
        assertThat(lesson.expectedCount).isEqualTo(1)
    }

    @Test
    fun `RF43_noLessonsTodayShowsNextLesson`() {
        deactivateEverySlot()
        val friday = slot(day = 5, start = "17:00", end = "19:00")

        val view = useCaseAt("12:00").view(Role.LEAD_TEACHER)

        assertThat(view.lessons).isEmpty()
        val next = checkNotNull(view.nextLesson)
        assertThat(next.slotId).isEqualTo(friday)
        assertThat(next.lessonDate).isEqualTo(LocalDate.of(2026, 11, 20))
    }

    @Test
    fun `RF43_noActiveSlotsHasNoNextLesson`() {
        deactivateEverySlot()

        val view = useCaseAt("12:00").view(Role.LEAD_TEACHER)

        assertThat(view.lessons).isEmpty()
        assertThat(view.nextLesson).isNull()
    }

    @Test
    fun `RF43_withLessonsTodayThereIsNoNextLesson`() {
        slot()

        assertThat(useCaseAt("12:00").view(Role.LEAD_TEACHER).nextLesson).isNull()
    }

    @Test
    fun `RF51_closedLessonListedAsClosedWithNoBookings`() {
        val closedSlot = slot(start = "09:00", end = "11:00")
        val openSlot = slot(start = "18:00", end = "20:00")
        fixtures.lessonClosure(closedSlot, today, reason = "Feriado")
        fixtures.booking(
            fixedStudent("Ana", closedSlot), closedSlot, type = "FIXED", status = "CANCELLED", date = today,
            cancellationReason = "WORKSHOP_CLOSURE",
        )

        val view = useCaseAt("12:00").view(Role.LEAD_TEACHER)

        val closedLesson = view.lessons.single { it.slotId == closedSlot }
        assertThat(closedLesson.closed).isTrue()
        assertThat(closedLesson.bookings).isEmpty()
        assertThat(closedLesson.expectedCount).isZero()
        assertThat(closedLesson.pendingAttendanceCount).isZero()
        assertThat(closedLesson.occupancy).isZero()
        assertThat(closedLesson.closureReason).isEqualTo("Feriado")
        val openLesson = view.lessons.single { it.slotId == openSlot }
        assertThat(openLesson.closed).isFalse()
        assertThat(openLesson.closureReason).isNull()
        assertThat(view.nextLesson).isNull()
    }

    @Test
    fun `DI233_onlyLessonTodayIsClosedStillShowsNextLesson`() {
        deactivateEverySlot()
        val thursdaySlot = slot()
        val friday = slot(day = 5, start = "17:00", end = "19:00")
        fixtures.lessonClosure(thursdaySlot, today)

        val view = useCaseAt("12:00").view(Role.LEAD_TEACHER)

        assertThat(view.lessons.map { it.slotId }).containsExactly(thursdaySlot)
        assertThat(view.lessons.single().closed).isTrue()
        val next = checkNotNull(view.nextLesson)
        assertThat(next.slotId).isEqualTo(friday)
        assertThat(next.lessonDate).isEqualTo(LocalDate.of(2026, 11, 20))
    }

    @Test
    fun `lessonPhase_inProgressDuringTheLesson`() {
        val slotId = slot(start = "18:00", end = "20:00")

        assertThat(lesson("17:59", slotId).phase).isEqualTo(LessonPhase.UPCOMING)
        assertThat(lesson("18:00", slotId).phase).isEqualTo(LessonPhase.IN_PROGRESS)
        assertThat(lesson("19:59", slotId).phase).isEqualTo(LessonPhase.IN_PROGRESS)
        assertThat(lesson("20:00", slotId).phase).isEqualTo(LessonPhase.FINISHED)
    }

    @Test
    fun `RF49_allowedMarksFollowTheStartOfTheLesson`() {
        val slotId = slot(start = "18:00", end = "20:00")
        book(fixedStudent("Ana", slotId), slotId)

        assertThat(lesson("17:00", slotId).bookings.single().allowedMarks).containsExactly(AttendanceMark.ABSENT)
        assertThat(lesson("18:00", slotId).bookings.single().allowedMarks)
            .containsExactlyInAnyOrder(AttendanceMark.PRESENT, AttendanceMark.ABSENT)
    }

    @Test
    fun `DI106_lateMarkIsFinalInToday`() {
        val slotId = slot(start = "11:00", end = "13:00")
        val bookingId = book(fixedStudent("Ana", slotId), slotId)
        val afterClose = Clock.fixed(
            LocalDateTime.parse("${today}T23:59:30").atZone(WorkshopTime.ZONE).toInstant(), ZoneOffset.UTC,
        )

        RecordLateAttendance(students, bookings, afterClose).record(bookingId, AttendanceMark.PRESENT, fixtures.user("LEAD_TEACHER"))

        val ana = lesson("23:59:30", slotId).bookings.single()
        assertThat(ana.allowedMarks).isEmpty()
    }
}
