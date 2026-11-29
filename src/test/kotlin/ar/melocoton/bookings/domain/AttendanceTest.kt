package ar.melocoton.bookings.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class AttendanceTest {

    // Thursday 19 November 2026; the lesson is at 18:00.
    private val lessonDate = LocalDate.of(2026, 11, 19)
    private val start = LocalTime.of(18, 0)
    private val capacity = 12
    private val at = Instant.parse("2026-11-19T21:00:00Z")

    private fun on(time: String, date: LocalDate = lessonDate) = LocalDateTime.of(date, LocalTime.parse(time))

    private fun booking(
        type: BookingType = BookingType.FIXED,
        status: BookingStatus = BookingStatus.SCHEDULED,
        recordedBy: Long? = null,
        recordedAt: Instant? = null,
    ) = Booking(10, 5, 1, lessonDate, type, status, null, recordedBy, recordedAt)

    private fun Booking.record(
        mark: AttendanceMark,
        now: LocalDateTime = on("18:30"),
        occupancy: Int = 3,
        recordedBy: Long = 7,
    ) = recordAttendance(mark, start, occupancy, capacity, recordedBy, now, at)

    // ---- recording ----

    @Test
    fun `CP12_presentBeforeStartIsRejectedAbsentIsAccepted`() {
        val now = on("17:55")

        assertThatThrownBy { booking().record(AttendanceMark.PRESENT, now) }
            .isInstanceOfSatisfying(AttendanceNotStarted::class.java) {
                assertThat(it.code).isEqualTo("attendance_not_started")
            }
        val absent = booking()
        assertThat(absent.record(AttendanceMark.ABSENT, now)).isTrue()
        assertThat(absent.status).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
    }

    @Test
    fun `RF49_presentFromTheStart`() {
        val booking = booking()

        booking.record(AttendanceMark.PRESENT, on("18:00"))

        assertThat(booking.status).isEqualTo(BookingStatus.PRESENT)
        assertThat(booking.attendanceRecordedBy).isEqualTo(7)
        assertThat(booking.attendanceRecordedAt).isEqualTo(at)
    }

    @Test
    fun `RF49_absentOnDropInStaysAbsent`() {
        val booking = booking(type = BookingType.DROP_IN)

        booking.record(AttendanceMark.ABSENT)

        assertThat(booking.status).isEqualTo(BookingStatus.ABSENT)
    }

    @Test
    fun `RF49_absentOnMakeupStaysAbsent`() {
        val booking = booking(type = BookingType.MAKEUP)

        booking.record(AttendanceMark.ABSENT)

        assertThat(booking.status).isEqualTo(BookingStatus.ABSENT)
    }

    @Test
    fun `RF49_correctionPresentToAbsentAndBack`() {
        val booking = booking()
        booking.record(AttendanceMark.PRESENT, recordedBy = 7)

        booking.record(AttendanceMark.ABSENT, recordedBy = 8)
        assertThat(booking.status).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)

        booking.record(AttendanceMark.PRESENT, recordedBy = 9)
        assertThat(booking.status).isEqualTo(BookingStatus.PRESENT)
        assertThat(booking.attendanceRecordedBy).isEqualTo(9)
    }

    @Test
    fun `RF49_otherDayIsRejected`() {
        listOf(lessonDate.minusDays(1), lessonDate.plusDays(1)).forEach { today ->
            assertThatThrownBy { booking().record(AttendanceMark.ABSENT, on("12:00", today)) }
                .isInstanceOfSatisfying(AttendanceWindowClosed::class.java) {
                    assertThat(it.code).isEqualTo("attendance_window_closed")
                }
        }
    }

    @Test
    fun `RF49_after2359IsRejected`() {
        assertThatCode { booking().record(AttendanceMark.PRESENT, LocalDateTime.of(lessonDate, LocalTime.of(23, 58, 59))) }
            .doesNotThrowAnyException()
        assertThatThrownBy { booking().record(AttendanceMark.PRESENT, LocalDateTime.of(lessonDate, LocalTime.of(23, 59))) }
            .isInstanceOf(AttendanceWindowClosed::class.java)
    }

    @Test
    fun `RF49_makeupCorrectionIsBlocked`() {
        val booking = booking(type = BookingType.MAKEUP, status = BookingStatus.PRESENT)

        assertThatThrownBy { booking.record(AttendanceMark.ABSENT) }
            .isInstanceOfSatisfying(AttendanceCorrectionBlocked::class.java) {
                assertThat(it.code).isEqualTo("attendance_correction_blocked")
                assertThat(it.message).isEqualTo("La asistencia a una recuperación no se puede corregir.")
            }
    }

    @Test
    fun `RF49_cancelledOrUnrecordedIsStatusConflict`() {
        listOf(BookingStatus.CANCELLED, BookingStatus.UNRECORDED).forEach { status ->
            assertThatThrownBy { booking(status = status).record(AttendanceMark.ABSENT) }
                .isInstanceOf(BookingStatusConflict::class.java)
        }
    }

    @Test
    fun `RF49_sameMarkIsNoOp`() {
        val booking = booking(status = BookingStatus.PRESENT, recordedBy = 7, recordedAt = at)

        val changed = booking.record(AttendanceMark.PRESENT, recordedBy = 8)

        assertThat(changed).isFalse()
        assertThat(booking.attendanceRecordedBy).isEqualTo(7)
    }

    @Test
    fun `RF49_dropInCorrectionToPresentNeedsFreePlace`() {
        val booking = booking(type = BookingType.DROP_IN, status = BookingStatus.ABSENT)

        assertThatThrownBy { booking.record(AttendanceMark.PRESENT, occupancy = capacity) }
            .isInstanceOf(CapacityFull::class.java)
        assertThat(booking.record(AttendanceMark.PRESENT, occupancy = capacity - 1)).isTrue()
    }

    @Test
    fun `RF49_fixedCorrectionToPresentMayExceedCapacity`() {
        val booking = booking(status = BookingStatus.ABSENT_RECOVERABLE)

        booking.record(AttendanceMark.PRESENT, occupancy = capacity)

        assertThat(booking.status).isEqualTo(BookingStatus.PRESENT)
    }

    // ---- effective status and window ----

    @Test
    fun `RN21_effectiveStatusTurnsScheduledIntoUnrecordedAfterTheWindow`() {
        val scheduled = BookingStatus.SCHEDULED

        assertThat(effectiveStatus(scheduled, lessonDate.minusDays(1), on("08:00"))).isEqualTo(BookingStatus.UNRECORDED)
        assertThat(effectiveStatus(scheduled, lessonDate, on("23:58"))).isEqualTo(BookingStatus.SCHEDULED)
        assertThat(effectiveStatus(scheduled, lessonDate, on("23:59"))).isEqualTo(BookingStatus.UNRECORDED)
        assertThat(effectiveStatus(scheduled, lessonDate.plusDays(1), on("08:00"))).isEqualTo(BookingStatus.SCHEDULED)
        (BookingStatus.entries - scheduled).forEach {
            assertThat(effectiveStatus(it, lessonDate.minusDays(1), on("23:59"))).isEqualTo(it)
        }
    }

    @Test
    fun `allowedMarks_beforeStartOnlyAbsent`() {
        val marks = allowedAttendanceMarks(BookingType.FIXED, BookingStatus.SCHEDULED, lessonDate, start, on("17:00"))

        assertThat(marks).containsExactly(AttendanceMark.ABSENT)
    }

    @Test
    fun `allowedMarks_presentAllowsOnlyAbsent`() {
        val marks = allowedAttendanceMarks(BookingType.FIXED, BookingStatus.PRESENT, lessonDate, start, on("18:30"))

        assertThat(marks).containsExactly(AttendanceMark.ABSENT)
    }

    @Test
    fun `allowedMarks_closedWindowIsEmpty`() {
        val marks = allowedAttendanceMarks(BookingType.FIXED, BookingStatus.SCHEDULED, lessonDate, start, on("23:59"))

        assertThat(marks).isEmpty()
    }

    @Test
    fun `lessonPhase_boundaries`() {
        val end = LocalTime.of(20, 0)

        assertThat(lessonPhase(lessonDate, start, end, on("17:59"))).isEqualTo(LessonPhase.UPCOMING)
        assertThat(lessonPhase(lessonDate, start, end, on("18:00"))).isEqualTo(LessonPhase.IN_PROGRESS)
        assertThat(lessonPhase(lessonDate, start, end, on("19:59"))).isEqualTo(LessonPhase.IN_PROGRESS)
        assertThat(lessonPhase(lessonDate, start, end, on("20:00"))).isEqualTo(LessonPhase.FINISHED)
    }

    @Test
    fun `RF43_nextLessonAfter`() {
        val schedules = listOf(
            SlotSchedule(1, DayOfWeek.THURSDAY, LocalTime.of(10, 0), LocalTime.of(12, 0)),
            SlotSchedule(2, DayOfWeek.SATURDAY, LocalTime.of(18, 0), LocalTime.of(20, 0)),
            SlotSchedule(3, DayOfWeek.SATURDAY, LocalTime.of(9, 0), LocalTime.of(11, 0)),
            SlotSchedule(4, DayOfWeek.SATURDAY, LocalTime.of(9, 0), LocalTime.of(11, 0)),
        )

        val next = nextLessonAfter(schedules, lessonDate)

        // The Thursday slot of the same date is excluded: its next lesson is a week away.
        assertThat(next).isEqualTo(NextLesson(3, LocalDate.of(2026, 11, 21), LocalTime.of(9, 0), LocalTime.of(11, 0)))
        assertThat(nextLessonAfter(emptyList(), lessonDate)).isNull()
    }

    @Test
    fun `DI95_lookbackStartIsThirtyDaysBefore`() {
        assertThat(unrecordedLookbackStart(lessonDate)).isEqualTo(LocalDate.of(2026, 10, 20))
    }

    // ---- late attendance (DI-106) ----

    private fun lateBooking(
        daysAgo: Long,
        today: LocalDate = lessonDate,
        type: BookingType = BookingType.FIXED,
        status: BookingStatus = BookingStatus.UNRECORDED,
    ) = Booking(10, 5, 1, today.minusDays(daysAgo), type, status, null)

    private fun Booking.recordLate(mark: AttendanceMark, now: LocalDateTime = on("12:00"), recordedBy: Long = 7) =
        recordLateAttendance(mark, recordedBy, now, at)

    @Test
    fun `DI106_lateMarkWithinWindow`() {
        val present = lateBooking(10)
        present.recordLate(AttendanceMark.PRESENT)
        assertThat(present.status).isEqualTo(BookingStatus.PRESENT)
        assertThat(present.attendanceRecordedBy).isEqualTo(7)
        assertThat(present.attendanceRecordedAt).isEqualTo(at)

        val absentFixed = lateBooking(10)
        absentFixed.recordLate(AttendanceMark.ABSENT)
        assertThat(absentFixed.status).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)

        val absentDropIn = lateBooking(10, type = BookingType.DROP_IN)
        absentDropIn.recordLate(AttendanceMark.ABSENT)
        assertThat(absentDropIn.status).isEqualTo(BookingStatus.ABSENT)
    }

    @Test
    fun `DI106_scheduledAfterCloseIsLateMarkable`() {
        val yesterday = lateBooking(1, status = BookingStatus.SCHEDULED)
        assertThatCode { yesterday.recordLate(AttendanceMark.PRESENT) }.doesNotThrowAnyException()

        val todayAfterClose = lateBooking(0, status = BookingStatus.SCHEDULED)
        assertThatCode { todayAfterClose.recordLate(AttendanceMark.PRESENT, on("23:59")) }.doesNotThrowAnyException()

        val todayBeforeClose = lateBooking(0, status = BookingStatus.SCHEDULED)
        assertThatThrownBy { todayBeforeClose.recordLate(AttendanceMark.PRESENT, LocalDateTime.of(lessonDate, LocalTime.of(23, 58, 59))) }
            .isInstanceOfSatisfying(BookingStatusConflict::class.java) {
                assertThat(it.code).isEqualTo("status_conflict")
            }
    }

    @Test
    fun `DI106_windowBoundary`() {
        assertThatCode { lateBooking(30).recordLate(AttendanceMark.PRESENT) }.doesNotThrowAnyException()
        assertThatThrownBy { lateBooking(31).recordLate(AttendanceMark.PRESENT) }
            .isInstanceOfSatisfying(LateAttendanceWindowClosed::class.java) {
                assertThat(it.code).isEqualTo("late_attendance_window_closed")
            }

        // Just after midnight "today" is already the workshop's new date, so the window moved by one day.
        val justAfterMidnight = LocalDateTime.of(lessonDate, LocalTime.of(0, 0, 30))
        assertThatCode { lateBooking(30).recordLate(AttendanceMark.PRESENT, justAfterMidnight) }.doesNotThrowAnyException()
        assertThatThrownBy { lateBooking(31).recordLate(AttendanceMark.PRESENT, justAfterMidnight) }
            .isInstanceOf(LateAttendanceWindowClosed::class.java)
    }

    @Test
    fun `DI106_outsideWindowRejected`() {
        val cancelled = lateBooking(40, status = BookingStatus.CANCELLED)

        assertThatThrownBy { cancelled.recordLate(AttendanceMark.PRESENT) }
            .isInstanceOf(LateAttendanceWindowClosed::class.java)
    }

    @Test
    fun `DI106_makeupRejected`() {
        val makeup = lateBooking(5, type = BookingType.MAKEUP)

        assertThatThrownBy { makeup.recordLate(AttendanceMark.PRESENT) }
            .isInstanceOfSatisfying(AttendanceCorrectionBlocked::class.java) {
                assertThat(it.code).isEqualTo("attendance_correction_blocked")
                assertThat(it.message).isEqualTo("Por ahora no se puede cargar tarde la asistencia de una recuperación.")
            }
    }

    @Test
    fun `DI106_secondLateMarkRejected`() {
        listOf(
            BookingStatus.PRESENT,
            BookingStatus.ABSENT,
            BookingStatus.ABSENT_RECOVERABLE,
            BookingStatus.CANCELLED,
        ).forEach { status ->
            val booking = lateBooking(5, status = status)

            assertThatThrownBy { booking.recordLate(AttendanceMark.PRESENT) }
                .isInstanceOf(BookingStatusConflict::class.java)
            assertThat(booking.status).isEqualTo(status)
            assertThat(booking.attendanceRecordedBy).isNull()
        }
    }

    private fun assertStatusConflict(booking: Booking, now: LocalDateTime, expectedMessage: String) {
        assertThatThrownBy { booking.recordLate(AttendanceMark.PRESENT, now) }
            .isInstanceOfSatisfying(BookingStatusConflict::class.java) {
                assertThat(it.code).isEqualTo("status_conflict")
                assertThat(it.message).isEqualTo(expectedMessage)
            }
    }

    @Test
    fun `DI109_cancelledBookingGetsCancelledMessage`() {
        assertStatusConflict(
            lateBooking(5, status = BookingStatus.CANCELLED),
            on("12:00"),
            "Esta reserva está cancelada: no hay asistencia para cargar.",
        )
    }

    @Test
    fun `DI109_dayNotClosedGetsNotClosedMessage`() {
        val notClosedMessage = "Esta clase todavía no cerró: hasta las 23:59 de su día, la asistencia se carga desde Hoy."

        assertStatusConflict(lateBooking(0, status = BookingStatus.SCHEDULED), on("12:00"), notClosedMessage)
        assertStatusConflict(lateBooking(-3, status = BookingStatus.SCHEDULED), on("12:00"), notClosedMessage)
    }

    @Test
    fun `DI109_alreadyMarkedGetsOtherTeacherMessage`() {
        val alreadyMarked = "Esta reserva ya no está sin registrar: puede que otra docente ya haya cargado la asistencia."

        listOf(BookingStatus.PRESENT, BookingStatus.ABSENT, BookingStatus.ABSENT_RECOVERABLE).forEach { status ->
            assertStatusConflict(lateBooking(5, status = status), on("12:00"), alreadyMarked)
        }
    }

    @Test
    fun `DI106_lateMarkIsFinal`() {
        listOf(LocalDateTime.of(lessonDate, LocalTime.of(23, 59, 30)), LocalDateTime.of(lessonDate.plusDays(1), LocalTime.of(10, 0)))
            .forEach { now ->
                val booking = booking()
                booking.recordLate(AttendanceMark.PRESENT, now)

                val marks = allowedAttendanceMarks(booking.type, booking.status, booking.lessonDate, start, now)
                assertThat(marks).isEmpty()
                assertThatThrownBy { booking.record(AttendanceMark.ABSENT, now) }.isInstanceOf(AttendanceWindowClosed::class.java)
            }
    }
}
