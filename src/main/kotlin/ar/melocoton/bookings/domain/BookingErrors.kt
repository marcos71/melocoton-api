package ar.melocoton.bookings.domain

import ar.melocoton.shared.domain.BusinessErrorKind
import ar.melocoton.shared.domain.BusinessRuleViolation

/** The lesson has no free place: no drop-in or make-up can take one (RF-11, DI-43). */
class CapacityFull : BusinessRuleViolation(
    code = "capacity_full",
    message = "No queda lugar en esa clase.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The student already has an active booking in that lesson (DI-41). */
class AlreadyBooked : BusinessRuleViolation(
    code = "already_booked",
    message = "El alumno ya tiene una reserva en esa clase.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The lesson has already started: it cannot be booked or cancelled (RF-09, RF-52, DI-44). */
class LessonAlreadyStarted : BusinessRuleViolation(
    code = "lesson_already_started",
    message = "La clase ya empezó.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The date does not fall on the slot's day, or is too far ahead (DI-44). */
class InvalidLessonDate(message: String) : BusinessRuleViolation(
    code = "invalid_lesson_date",
    message = message,
    kind = BusinessErrorKind.INVALID,
)

/** The booking does not exist, is not the student's, or is not of the expected type. */
class BookingNotFound : BusinessRuleViolation(
    code = "not_found",
    message = "No existe esa reserva.",
    kind = BusinessErrorKind.NOT_FOUND,
)

/** The booking is not in a state that allows the operation (only a scheduled one can be cancelled). */
class BookingStatusConflict(
    message: String = "La reserva ya no está programada, así que no se puede cancelar.",
) : BusinessRuleViolation(
    code = "status_conflict",
    message = message,
    kind = BusinessErrorKind.CONFLICT,
)

/** The date range of a lessons query is inverted or spans more than 3 months (DI-56). */
class InvalidDateRange(message: String) : BusinessRuleViolation(
    code = "invalid_date_range",
    message = message,
    kind = BusinessErrorKind.INVALID,
)

/** A Presente cannot be recorded before the lesson starts; only Ausente can (D-12). */
class AttendanceNotStarted : BusinessRuleViolation(
    code = "attendance_not_started",
    message = "La clase todavía no empezó: por ahora solo se puede marcar Ausente.",
    kind = BusinessErrorKind.CONFLICT,
)

/** Attendance is recorded or corrected only on the day of the lesson, until 23:59 (D-02, DI-97). */
class AttendanceWindowClosed : BusinessRuleViolation(
    code = "attendance_window_closed",
    message = "La asistencia solo se carga el día de la clase, hasta las 23:59.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The lesson is older than the late-attendance window, so its attendance can no longer be recorded (DI-106, DI-95). */
class LateAttendanceWindowClosed : BusinessRuleViolation(
    code = "late_attendance_window_closed",
    message = "Pasaron más de 30 días desde la clase: ya no se puede cargar la asistencia.",
    kind = BusinessErrorKind.CONFLICT,
)

/** A make-up's attendance cannot be corrected once recorded (D-16). */
class AttendanceCorrectionBlocked(
    message: String = "La asistencia a una recuperación no se puede corregir.",
) : BusinessRuleViolation(
    code = "attendance_correction_blocked",
    message = message,
    kind = BusinessErrorKind.CONFLICT,
)

/** `details` of `late_cancellation_not_confirmed` (DI-22): the student has to confirm and send the request again. */
data class LateCancellationDetails(val requiresConfirmation: Boolean)

/** Cancelling a make-up less than 24 hours before it forfeits the month's make-up (RN-08, DI-22). */
class LateCancellationNotConfirmed : BusinessRuleViolation(
    code = "late_cancellation_not_confirmed",
    message = "Faltan menos de 24 horas para la clase: si se cancela, la recuperación del mes no se devuelve " +
        "y la ausencia queda No recuperable.",
    kind = BusinessErrorKind.CONFLICT,
    details = LateCancellationDetails(requiresConfirmation = true),
)

/** The lesson was already closed by the workshop (RF-51, CU-19 1b): it cannot be closed again, nor booked. */
class LessonAlreadyClosed : BusinessRuleViolation(
    code = "lesson_already_closed",
    message = "Esa clase ya está cerrada por el taller.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The closure reason is blank or too long (RF-51). */
class InvalidClosureReason(message: String) : BusinessRuleViolation(
    code = "validation_error",
    message = message,
    kind = BusinessErrorKind.INVALID,
)

/** An inactive slot has no lessons to close. The bookings domain cannot use the slots one (DI-21). */
class LessonSlotInactive : BusinessRuleViolation(
    code = "status_conflict",
    message = "El turno está desactivado: no tiene clases para cerrar.",
    kind = BusinessErrorKind.CONFLICT,
)
