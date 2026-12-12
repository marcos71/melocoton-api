package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.MakeupCandidateKind
import ar.melocoton.bookings.domain.MakeupEntitlementStatus
import ar.melocoton.bookings.domain.MonthEntitlement
import ar.melocoton.makeups.application.CalendarBooking
import ar.melocoton.makeups.application.CancelledMakeup
import ar.melocoton.makeups.application.MakeupCandidate
import ar.melocoton.makeups.application.MakeupTargetLesson
import ar.melocoton.makeups.application.MakeupTargets
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

private const val TIME_EXAMPLE = "18:00"

/** Body of the POST of a make-up request, the student's own and the teacher's on their behalf (RF-14). */
class RequestMakeupRequest(
    val originalBookingId: Long,
    val targetSlotId: Long,
    @field:Schema(type = "string", format = "date", example = "2026-12-01", description = "A date on the target slot's weekday")
    val targetDate: LocalDate,
)

/** An absence, or a closed lesson with an exceptional make-up, that can be recovered (RF-14, RF-63). */
data class MakeupCandidateResponse(
    val bookingId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(description = "ABSENCE: a fixed absence (RN-01 applies). EXCEPTIONAL: a lesson closed by the workshop (RF-63, D-36)")
    val kind: MakeupCandidateKind,
    @field:Schema(type = "string", format = "date", description = "First day the request can be made")
    val requestableFrom: LocalDate,
    @field:Schema(type = "string", format = "date", description = "Last day the request can be made, inclusive")
    val requestDeadline: LocalDate,
    @field:Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-11", nullable = true, description = "Month of the entitlement the request would use; null for EXCEPTIONAL (RN-01 does not apply)")
    val entitlementMonth: YearMonth?,
    @field:Schema(description = "State of the right; for EXCEPTIONAL, the state of the exceptional make-up itself")
    val entitlementStatus: MakeupEntitlementStatus,
)

/** A lesson a make-up can be requested for. */
data class MakeupTargetResponse(
    val slotId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = "20:00", description = "HH:mm")
    val endTime: LocalTime,
    val freeSpots: Int,
)

/** The lessons on offer and the last day a make-up can be requested for. */
data class MakeupTargetsResponse(
    @field:Schema(type = "string", format = "date")
    val horizonEnd: LocalDate,
    val lessons: List<MakeupTargetResponse>,
)

fun MakeupCandidate.toResponse() = MakeupCandidateResponse(
    bookingId, lessonDate, startTime, kind, requestableFrom, requestDeadline, entitlementMonth, entitlementStatus,
)

fun MakeupTargetLesson.toResponse() = MakeupTargetResponse(slotId, lessonDate, startTime, endTime, freeSpots)

fun MakeupTargets.toResponse() = MakeupTargetsResponse(horizonEnd, lessons.map { it.toResponse() })

/** Body of the POST that cancels a make-up booking (CU-09). Sending true confirms a cancellation less than 24 hours ahead (DI-22). */
class CancelMakeupRequest(val acceptLateCancellation: Boolean = false)

/** A cancelled make-up and whether the month's entitlement went back to the student (RN-08). */
data class CancelledMakeupResponse(
    val booking: CancelledMakeupBookingResponse,
    @field:Schema(description = "True when the right was returned: the month's make-up right for an ABSENCE make-up, or the exceptional make-up itself for an EXCEPTIONAL one (DI-202)")
    val entitlementRestored: Boolean,
)

data class CancelledMakeupBookingResponse(
    val id: Long,
    val slotId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    val status: BookingStatus,
    @field:Schema(description = "True when it was cancelled less than 24 hours ahead (RN-08)")
    val lateCancellation: Boolean,
)

fun CancelledMakeup.toResponse() = CancelledMakeupResponse(
    CancelledMakeupBookingResponse(booking.id, booking.slotId, booking.lessonDate, booking.status, booking.lateCancellation),
    entitlementRestored,
)

/** A booking of the calendar, with the status it has now (RN-21). */
data class CalendarBookingResponse(
    val id: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = "20:00", description = "HH:mm")
    val endTime: LocalTime,
    val type: BookingType,
    val status: BookingStatus,
    val cancellationReason: CancellationReason?,
    @field:Schema(nullable = true, description = "Why the workshop closed the lesson, as the teacher wrote it; only when cancellationReason is WORKSHOP_CLOSURE (RF-51)")
    val closureReason: String?,
    @field:Schema(description = "The absence a make-up recovers; null for any other booking")
    val originalBookingId: Long?,
    @field:Schema(type = "string", format = "date", nullable = true, description = "Date of that absence")
    val originalLessonDate: LocalDate?,
    @field:Schema(nullable = true, description = "For a make-up, what it recovers: ABSENCE (RN-01 applies) or EXCEPTIONAL, a lesson closed by the workshop (RF-63, DI-202). Null for any other booking")
    val originalKind: MakeupCandidateKind?,
    @field:Schema(type = "string", format = "date", nullable = true, description = "Last day to ask for a make-up, inclusive; when status is ABSENT_RECOVERABLE, and also for a closed lesson whose exceptional make-up is available")
    val requestDeadline: LocalDate?,
)

/** The bookings of a month (CU-06, RF-12), by date and start time. */
data class CalendarResponse(val bookings: List<CalendarBookingResponse>)

fun List<CalendarBooking>.toResponse() = CalendarResponse(
    map {
        CalendarBookingResponse(
            it.id, it.lessonDate, it.startTime, it.endTime, it.type, it.status, it.cancellationReason, it.closureReason,
            it.originalBookingId, it.originalLessonDate, it.originalKind, it.requestDeadline,
        )
    },
)

/** The state of one month's make-up entitlement and how many of its absences can still be recovered (RF-13, DI-147). */
data class MakeupEntitlementResponse(
    @field:Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-11")
    val entitlementMonth: YearMonth,
    val status: MakeupEntitlementStatus,
    val recoverableAbsences: Int,
)

fun MonthEntitlement.toResponse() = MakeupEntitlementResponse(entitlementMonth, status, recoverableAbsences)
