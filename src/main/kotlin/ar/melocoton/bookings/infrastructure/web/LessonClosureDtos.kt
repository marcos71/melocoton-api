package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.application.LessonClosureImpact
import ar.melocoton.bookings.application.LessonClosureResult
import ar.melocoton.bookings.application.port.ClosureDropIn
import ar.melocoton.bookings.domain.CLOSURE_REASON_MAX_LENGTH
import ar.melocoton.bookings.domain.LessonClosure
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** A drop-in student of the lesson, with the phone the teacher needs to warn them (CU-19 4c). */
data class ClosureDropInResponse(val studentId: Long, val name: String, val phone: String)

/** What closing a lesson would reach (CU-19 2). */
data class LessonClosureImpactResponse(
    val slotId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(type = "string", example = "18:00", description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = "20:00", description = "HH:mm")
    val endTime: LocalTime,
    @field:Schema(description = "Scheduled fixed bookings: each one becomes an exceptional make-up")
    val fixedBookings: Int,
    @field:Schema(description = "Scheduled make-up bookings: they are returned and their absence stays recoverable")
    val makeupBookings: Int,
    @field:Schema(description = "Open make-up requests that would book this lesson")
    val openRequests: Int,
    @field:Schema(description = "Students with a drop-in booking: the teacher warns them and the payment is untouched")
    val dropIns: List<ClosureDropInResponse>,
)

/** The body of the closure. */
data class CloseLessonRequest(
    @field:Schema(description = "Why the workshop does not open, shown to the students; at most $CLOSURE_REASON_MAX_LENGTH characters")
    val reason: String,
)

/** The stored closure (D-47). */
data class LessonClosureResponse(
    val id: Long,
    val slotId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    val reason: String,
    val createdAt: Instant,
)

/** What closing the lesson did (CU-19 4). */
data class CloseLessonResponse(
    val closure: LessonClosureResponse,
    @field:Schema(description = "Fixed bookings cancelled: the number of exceptional make-ups granted")
    val fixedBookings: Int,
    val makeupBookings: Int,
    val dropInBookings: Int,
    @field:Schema(description = "Open make-up requests that were cancelled")
    val makeupRequests: Int,
    @field:Schema(description = "Drop-in students to warn")
    val dropIns: List<ClosureDropInResponse>,
)

private fun ClosureDropIn.toResponse() = ClosureDropInResponse(studentId, name, phone)

private fun LessonClosure.toResponse() = LessonClosureResponse(id, slotId, lessonDate, reason, createdAt)

fun LessonClosureImpact.toResponse() = LessonClosureImpactResponse(
    slotId = slot.id,
    lessonDate = lessonDate,
    startTime = slot.startTime,
    endTime = slot.endTime,
    fixedBookings = rows.fixedBookings,
    makeupBookings = rows.makeupBookings,
    openRequests = rows.openRequests,
    dropIns = rows.dropIns.map { it.toResponse() },
)

fun LessonClosureResult.toResponse() = CloseLessonResponse(
    closure = closure.toResponse(),
    fixedBookings = fixedBookings,
    makeupBookings = makeupBookings,
    dropInBookings = dropInBookings,
    makeupRequests = makeupRequests,
    dropIns = dropIns.map { it.toResponse() },
)
