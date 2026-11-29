package ar.melocoton.bookings.domain

import ar.melocoton.shared.domain.BusinessRuleViolation
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** What the teacher marks for a booking (CU-18); the resulting status depends on the booking type. */
enum class AttendanceMark { PRESENT, ABSENT }

/** The attendance of a lesson is recorded on its day until this time, exclusive (D-02, DI-97). */
val ATTENDANCE_CLOSES_AT: LocalTime = LocalTime.of(23, 59)

/** How many days back the Pendientes list looks for unrecorded bookings, inclusive (DI-95). */
const val UNRECORDED_LOOKBACK_DAYS = 30L

private val RECORDABLE_STATUSES = setOf(
    BookingStatus.SCHEDULED,
    BookingStatus.PRESENT,
    BookingStatus.ABSENT,
    BookingStatus.ABSENT_RECOVERABLE,
)

/** Attendance of a lesson can be recorded or corrected only on its day, before 23:59 (D-02, DI-97). */
fun attendanceWindowOpen(lessonDate: LocalDate, now: LocalDateTime): Boolean =
    now.toLocalDate() == lessonDate && now.toLocalTime() < ATTENDANCE_CLOSES_AT

/**
 * The latest lesson date whose attendance window has closed: today from 23:59 on, yesterday before.
 * Every scheduled booking on or before it is effectively unrecorded (RN-21).
 */
fun lastClosedLessonDate(now: LocalDateTime): LocalDate =
    if (now.toLocalTime() >= ATTENDANCE_CLOSES_AT) now.toLocalDate() else now.toLocalDate().minusDays(1)

/** RN-21: a scheduled booking whose attendance window has closed reads as unrecorded; any other status is unchanged. */
fun effectiveStatus(status: BookingStatus, lessonDate: LocalDate, now: LocalDateTime): BookingStatus =
    if (status == BookingStatus.SCHEDULED && lessonDate <= lastClosedLessonDate(now)) BookingStatus.UNRECORDED else status

/** The status a mark leads to. An absent fixed booking can be made up; a drop-in or make-up cannot (RN-16, D-15). */
fun attendanceResult(type: BookingType, mark: AttendanceMark): BookingStatus = when (mark) {
    AttendanceMark.PRESENT -> BookingStatus.PRESENT
    AttendanceMark.ABSENT -> if (type == BookingType.FIXED) BookingStatus.ABSENT_RECOVERABLE else BookingStatus.ABSENT
}

/**
 * The first rule that forbids recording [mark] on the booking, or null when it is allowed. The order is part
 * of the contract: the window comes first, then the status, then the make-up block, then the start time.
 *
 * In iteration 6, D-16's second case (an original absence with an open or approved request) is added here.
 */
fun attendanceViolation(
    type: BookingType,
    status: BookingStatus,
    lessonDate: LocalDate,
    slotStartTime: LocalTime,
    mark: AttendanceMark,
    now: LocalDateTime,
): BusinessRuleViolation? = when {
    !attendanceWindowOpen(lessonDate, now) -> AttendanceWindowClosed()
    status !in RECORDABLE_STATUSES -> BookingStatusConflict()
    type == BookingType.MAKEUP && status != BookingStatus.SCHEDULED -> AttendanceCorrectionBlocked()
    mark == AttendanceMark.PRESENT && !lessonHasStarted(lessonDate, slotStartTime, now) -> AttendanceNotStarted()
    else -> null
}

/**
 * The marks the teacher can still apply: those with no violation that would change the status (DI-70 style,
 * so the PWA can disable the buttons). Capacity is ignored on purpose; the API still validates it.
 */
fun allowedAttendanceMarks(
    type: BookingType,
    status: BookingStatus,
    lessonDate: LocalDate,
    slotStartTime: LocalTime,
    now: LocalDateTime,
): Set<AttendanceMark> = AttendanceMark.entries
    .filter { attendanceViolation(type, status, lessonDate, slotStartTime, it, now) == null }
    .filter { attendanceResult(type, it) != status }
    .toSet()

private const val LATE_ATTENDANCE_CANCELLED_MESSAGE = "Esta reserva está cancelada: no hay asistencia para cargar."
private const val LATE_ATTENDANCE_NOT_CLOSED_MESSAGE =
    "Esta clase todavía no cerró: hasta las 23:59 de su día, la asistencia se carga desde Hoy."
private const val LATE_ATTENDANCE_ALREADY_MARKED_MESSAGE =
    "Esta reserva ya no está sin registrar: puede que otra docente ya haya cargado la asistencia."

private const val LATE_ATTENDANCE_MAKEUP_MESSAGE =
    "Por ahora no se puede cargar tarde la asistencia de una recuperación."

/** The 409 for a booking that is not effectively unrecorded, worded for the state it is in (DI-109). */
private fun lateAttendanceStatusConflict(effectiveStatus: BookingStatus) = BookingStatusConflict(
    when (effectiveStatus) {
        BookingStatus.CANCELLED -> LATE_ATTENDANCE_CANCELLED_MESSAGE
        BookingStatus.SCHEDULED -> LATE_ATTENDANCE_NOT_CLOSED_MESSAGE
        else -> LATE_ATTENDANCE_ALREADY_MARKED_MESSAGE
    },
)

/**
 * The first rule that forbids recording attendance afterwards (DI-106), or null when it is allowed. The order is
 * part of the contract: the window, then the status, then the make-up block. The status conflict says why the
 * booking is not unrecorded: cancelled, day not closed yet, or already marked (DI-109).
 *
 * The window is the one of Pendientes, [unrecordedLookbackStart], inclusive. There is no start-time check (the
 * lesson is over) and no capacity check (DI-98 does not apply). Make-ups arrive in iteration 6.
 */
fun lateAttendanceViolation(
    type: BookingType,
    status: BookingStatus,
    lessonDate: LocalDate,
    now: LocalDateTime,
): BusinessRuleViolation? {
    val current = effectiveStatus(status, lessonDate, now)
    return when {
        lessonDate < unrecordedLookbackStart(now.toLocalDate()) -> LateAttendanceWindowClosed()
        current != BookingStatus.UNRECORDED -> lateAttendanceStatusConflict(current)
        type == BookingType.MAKEUP -> AttendanceCorrectionBlocked(LATE_ATTENDANCE_MAKEUP_MESSAGE)
        else -> null
    }
}

/** First date of the Pendientes lookback, inclusive (DI-95). */
fun unrecordedLookbackStart(today: LocalDate): LocalDate = today.minusDays(UNRECORDED_LOOKBACK_DAYS)
