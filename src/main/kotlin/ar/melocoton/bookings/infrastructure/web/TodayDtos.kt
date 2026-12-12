package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.application.port.TodayBooking
import ar.melocoton.bookings.application.port.TodayLesson
import ar.melocoton.bookings.application.port.TodayPiece
import ar.melocoton.bookings.application.port.TodayStudent
import ar.melocoton.bookings.application.port.TodayView
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.LessonPhase
import ar.melocoton.bookings.domain.NextLesson
import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.pieces.domain.PendingAction
import ar.melocoton.pieces.domain.PieceStatus
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.time.LocalTime

/**
 * The Hoy screen (CU-05, RF-41). The only payment data every teacher gets is [TodayBookingResponse.prepaymentStatus]
 * (D-29). [TodayBookingResponse.paymentStanding] is filled only for the lead teacher; the use case decides it
 * from the caller's role (DI-93), never the controller or the PWA.
 */
data class TodayResponse(
    @field:Schema(type = "string", format = "date", example = "2026-12-03", description = "Today in the workshop time zone")
    val date: LocalDate,
    @field:Schema(description = "Every active slot of today's weekday by start time, closed ones included and marked (DI-102, DI-233)")
    val lessons: List<TodayLessonResponse>,
    @field:Schema(description = "Only when no lesson is given today: none, or all closed (RF-43, DI-233); null when there are no active slots")
    val nextLesson: NextLessonResponse?,
)

data class TodayLessonResponse(
    val slotId: Long,
    @field:Schema(type = "string", example = "18:00", description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = "20:00", description = "HH:mm")
    val endTime: LocalTime,
    val phase: LessonPhase,
    @field:Schema(description = "The slot's maximum capacity")
    val capacity: Int,
    @field:Schema(description = "Occupied places: scheduled and present bookings of any type (RN-02)")
    val occupancy: Int,
    @field:Schema(description = "More places occupied than the capacity (DI-43)")
    val overbooked: Boolean,
    @field:Schema(description = "The workshop closed this lesson (RF-51): nobody comes that day")
    val closed: Boolean,
    @field:Schema(description = "Why the workshop closed this lesson (D-47, DI-233); null when not closed")
    val closureReason: String?,
    @field:Schema(description = "Bookings of the lesson that are not cancelled: the M of \"Falta registrar: N de M\"")
    val expectedCount: Int,
    @field:Schema(description = "Bookings still waiting for attendance: the N of \"Falta registrar: N de M\" (DI-49)")
    val pendingAttendanceCount: Int,
    @field:Schema(description = "By student name, an order that does not change when attendance is recorded (DI-92)")
    val bookings: List<TodayBookingResponse>,
)

data class TodayBookingResponse(
    val id: Long,
    val type: BookingType,
    @field:Schema(description = "Effective status: a scheduled booking after 23:59 reads as UNRECORDED (RN-21)")
    val status: BookingStatus,
    @field:Schema(description = "The marks the teacher can still apply; empty when the window is closed (DI-70)")
    val allowedMarks: List<AttendanceMark>,
    val student: StudentContactResponse,
    @field:Schema(description = "Only for a drop-in class; null for any other type (RN-11)")
    val prepaymentStatus: PrepaymentStatus?,
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:Schema(description = "Only for the lead teacher and a monthly student (D-29, DI-93); the key is missing otherwise")
    val paymentStanding: PaymentStanding?,
    @field:Schema(description = "The student's pieces that are neither voided nor finished (DI-100), by id")
    val pieces: List<TodayPieceResponse>,
)

/** The student's contact data, which both teachers see (D-29, DI-92). Shared with the Pendientes read. */
data class StudentContactResponse(
    val id: Long,
    val name: String,
    val phone: String,
)

data class TodayPieceResponse(
    val id: Long,
    val name: String,
    val status: PieceStatus,
    @field:Schema(description = "The next step the piece needs; null when it is finished (RF-42)")
    val pendingAction: PendingAction?,
    @field:Schema(description = "The status \"Pasar a X\" leads to; null when it is finished (DI-70)")
    val advanceTo: PieceStatus?,
)

data class NextLessonResponse(
    val slotId: Long,
    @field:Schema(type = "string", format = "date", example = "2026-12-03")
    val lessonDate: LocalDate,
    @field:Schema(type = "string", example = "18:00", description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = "20:00", description = "HH:mm")
    val endTime: LocalTime,
)

fun TodayView.toResponse() = TodayResponse(date, lessons.map { it.toResponse() }, nextLesson?.toResponse())

private fun TodayLesson.toResponse() = TodayLessonResponse(
    slotId = slotId,
    startTime = startTime,
    endTime = endTime,
    phase = phase,
    capacity = capacity,
    occupancy = occupancy,
    overbooked = overbooked,
    closed = closed,
    closureReason = closureReason,
    expectedCount = expectedCount,
    pendingAttendanceCount = pendingAttendanceCount,
    bookings = bookings.map { it.toResponse() },
)

private fun TodayBooking.toResponse() = TodayBookingResponse(
    id = id,
    type = type,
    status = status,
    allowedMarks = allowedMarks.sorted(),
    student = student.toResponse(),
    prepaymentStatus = prepaymentStatus,
    paymentStanding = paymentStanding,
    pieces = pieces.map { it.toResponse() },
)

private fun TodayStudent.toResponse() = StudentContactResponse(id, name, phone)

private fun TodayPiece.toResponse() = TodayPieceResponse(id, name, status, pendingAction, advanceTo)

private fun NextLesson.toResponse() = NextLessonResponse(slotId, lessonDate, startTime, endTime)
