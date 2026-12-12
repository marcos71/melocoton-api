package ar.melocoton.bookings.application.port

import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.LessonPhase
import ar.melocoton.bookings.domain.NextLesson
import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.pieces.domain.PendingAction
import ar.melocoton.pieces.domain.PieceStatus
import java.time.LocalDate
import java.time.LocalTime

/** A booking of a lesson of today with its student, as the query returns it. [prepaid] is true when a drop-in class payment exists (RN-11). */
data class TodayBookingRow(
    val id: Long,
    val slotId: Long,
    val lessonDate: LocalDate,
    val type: BookingType,
    val status: BookingStatus,
    val studentId: Long,
    val studentName: String,
    val studentPhone: String,
    val prepaid: Boolean,
)

/** A piece that is still being worked on, as the query returns it. */
data class TodayPieceRow(val id: Long, val studentId: Long, val name: String, val status: PieceStatus)

/** The Hoy screen (CU-05, RF-41). [nextLesson] is set only when no lesson is given today: none, or all closed (RF-43, DI-233). */
data class TodayView(val date: LocalDate, val lessons: List<TodayLesson>, val nextLesson: NextLesson?)

/**
 * A lesson of today. [expectedCount] is every booking that is not cancelled; [pendingAttendanceCount] those
 * still waiting for attendance, "Falta registrar: N de M" (DI-49). [closed]: the workshop closed this lesson
 * (RF-51, DI-233); it has no bookings. [closureReason]: the reason the lead teacher wrote when closing (D-47, DI-233);
 * null when not closed.
 */
data class TodayLesson(
    val slotId: Long,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val phase: LessonPhase,
    val capacity: Int,
    val occupancy: Int,
    val overbooked: Boolean,
    val closed: Boolean,
    val closureReason: String?,
    val expectedCount: Int,
    val pendingAttendanceCount: Int,
    val bookings: List<TodayBooking>,
)

/** A booking of today. [status] is the effective one (RN-21). */
data class TodayBooking(
    val id: Long,
    val type: BookingType,
    val status: BookingStatus,
    val allowedMarks: Set<AttendanceMark>,
    val student: TodayStudent,
    val prepaymentStatus: PrepaymentStatus?,
    /** Only for the lead teacher and a monthly student (D-29, DI-93, DI-126). */
    val paymentStanding: PaymentStanding?,
    val pieces: List<TodayPiece>,
)

/** The student's contact data, which both teachers see (D-29, DI-92). */
data class TodayStudent(val id: Long, val name: String, val phone: String)

/** A piece with the next step it needs; [advanceTo] is the status "Pasar a X" leads to (DI-70). */
data class TodayPiece(
    val id: Long,
    val name: String,
    val status: PieceStatus,
    val pendingAction: PendingAction?,
    val advanceTo: PieceStatus?,
)
