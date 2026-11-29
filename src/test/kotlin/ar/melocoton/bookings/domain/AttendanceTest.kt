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

    private fun Booking.undo(now: LocalDateTime = on("18:30"), occupancy: Int = 3) =
        undoAttendance(occupancy, capacity, now)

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

    // ---- undo ----

    @Test
    fun `DI49_undoPresentReturnsToScheduledAndClearsRecorder`() {
        val booking = booking(status = BookingStatus.PRESENT, recordedBy = 7, recordedAt = at)

        assertThat(booking.undo()).isTrue()

        assertThat(booking.status).isEqualTo(BookingStatus.SCHEDULED)
        assertThat(booking.attendanceRecordedBy).isNull()
        assertThat(booking.attendanceRecordedAt).isNull()
    }

    @Test
    fun `DI49_undoAbsentRecoverableOnFixedReturnsToScheduled`() {
        val booking = booking(status = BookingStatus.ABSENT_RECOVERABLE, recordedBy = 7, recordedAt = at)

        booking.undo()

        assertThat(booking.status).isEqualTo(BookingStatus.SCHEDULED)
    }

    @Test
    fun `DI49_undoAbsentOnDropInReturnsToScheduled`() {
        val booking = booking(type = BookingType.DROP_IN, status = BookingStatus.ABSENT, recordedBy = 7, recordedAt = at)

        booking.undo()

        assertThat(booking.status).isEqualTo(BookingStatus.SCHEDULED)
    }

    @Test
    fun `DI49_undoBeforeStartIsAllowed`() {
        val booking = booking()
        booking.record(AttendanceMark.ABSENT, on("10:00"))

        booking.undo(on("10:05"))

        assertThat(booking.status).isEqualTo(BookingStatus.SCHEDULED)
    }

    @Test
    fun `DI49_undoOtherDayIsWindowClosed`() {
        listOf(lessonDate.minusDays(1), lessonDate.plusDays(1)).forEach { today ->
            val booking = booking(status = BookingStatus.PRESENT, recordedBy = 7, recordedAt = at)
            assertThatThrownBy { booking.undo(on("12:00", today)) }.isInstanceOf(AttendanceWindowClosed::class.java)
        }
    }

    @Test
    fun `DI49_undoAt2359IsWindowClosed`() {
        val ok = booking(status = BookingStatus.PRESENT, recordedBy = 7, recordedAt = at)
        assertThatCode { ok.undo(LocalDateTime.of(lessonDate, LocalTime.of(23, 58, 59))) }.doesNotThrowAnyException()

        val late = booking(status = BookingStatus.PRESENT, recordedBy = 7, recordedAt = at)
        assertThatThrownBy { late.undo(LocalDateTime.of(lessonDate, LocalTime.of(23, 59))) }
            .isInstanceOf(AttendanceWindowClosed::class.java)
    }

    @Test
    fun `DI49_undoMakeupIsCorrectionBlocked`() {
        val booking = booking(type = BookingType.MAKEUP, status = BookingStatus.PRESENT, recordedBy = 7, recordedAt = at)

        assertThatThrownBy { booking.undo() }.isInstanceOf(AttendanceCorrectionBlocked::class.java)
    }

    @Test
    fun `DI49_undoCancelledOrUnrecordedIsStatusConflict`() {
        listOf(BookingStatus.CANCELLED, BookingStatus.UNRECORDED).forEach { status ->
            assertThatThrownBy { booking(status = status).undo() }.isInstanceOf(BookingStatusConflict::class.java)
        }
    }

    @Test
    fun `DI49_undoScheduledIsNoOp`() {
        assertThat(booking().undo()).isFalse()
    }

    @Test
    fun `DI49_undoDropInAbsentInFullLessonIsCapacityFull`() {
        val booking = booking(type = BookingType.DROP_IN, status = BookingStatus.ABSENT, recordedBy = 7, recordedAt = at)

        assertThatThrownBy { booking.undo(occupancy = capacity) }.isInstanceOf(CapacityFull::class.java)
        assertThat(booking.status).isEqualTo(BookingStatus.ABSENT)
    }

    @Test
    fun `DI49_undoFixedAbsentMayExceedCapacity`() {
        val booking = booking(status = BookingStatus.ABSENT_RECOVERABLE, recordedBy = 7, recordedAt = at)

        booking.undo(occupancy = capacity)

        assertThat(booking.status).isEqualTo(BookingStatus.SCHEDULED)
    }

    @Test
    fun `DI49_undoAllowed_falseForScheduledAndClosedWindow_trueForMarked`() {
        val type = BookingType.FIXED
        assertThat(attendanceUndoAllowed(type, BookingStatus.SCHEDULED, lessonDate, on("18:30"))).isFalse()
        assertThat(attendanceUndoAllowed(type, BookingStatus.PRESENT, lessonDate, on("18:30"))).isTrue()
        assertThat(attendanceUndoAllowed(type, BookingStatus.ABSENT_RECOVERABLE, lessonDate, on("18:30"))).isTrue()
        assertThat(attendanceUndoAllowed(type, BookingStatus.PRESENT, lessonDate, on("23:59"))).isFalse()
        assertThat(attendanceUndoAllowed(BookingType.MAKEUP, BookingStatus.PRESENT, lessonDate, on("18:30"))).isFalse()
    }
}
