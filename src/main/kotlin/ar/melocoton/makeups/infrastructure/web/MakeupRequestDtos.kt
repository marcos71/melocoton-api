package ar.melocoton.makeups.infrastructure.web

import ar.melocoton.bookings.domain.MakeupCandidateKind
import ar.melocoton.makeups.application.MakeupRequestDetail
import ar.melocoton.makeups.application.MakeupRequestView
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.makeups.domain.RequestCloseReason
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.shared.domain.WorkshopTime
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

private const val TIME_EXAMPLE = "18:00"

/** The absence, or closed lesson, the request wants to recover. */
data class OriginalLessonResponse(
    val bookingId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(description = "EXCEPTIONAL when the original is a lesson closed by the workshop (RF-63)")
    val kind: MakeupCandidateKind,
)

/** A lesson of a request: the one asked for, or the one the teacher proposed. */
data class RequestedLessonResponse(
    val slotId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
)

/** A make-up request with the status it has now (RN-21). */
data class MakeupRequestResponse(
    val id: Long,
    val studentId: Long,
    val status: MakeupRequestStatus,
    @field:Schema(description = "Why the request closed; null while it is open or approved")
    val closeReason: RequestCloseReason?,
    val original: OriginalLessonResponse,
    val target: RequestedLessonResponse,
    @field:Schema(description = "The teacher's counter-proposal; null when there is none")
    val proposed: RequestedLessonResponse?,
    @field:Schema(description = "When the counter-proposal expires; null when there is none")
    val expiresAt: Instant?,
    @field:Schema(description = "Why the teacher rejected the request; null otherwise")
    val reason: String?,
    val createdAt: Instant,
    @field:Schema(description = "The make-up booking an approved request created; null before that")
    val makeupBookingId: Long?,
)

fun MakeupRequestView.toResponse(): MakeupRequestResponse {
    val request = row.request
    return MakeupRequestResponse(
        id = request.id,
        studentId = request.studentId,
        status = status,
        closeReason = closeReason,
        original = OriginalLessonResponse(request.originalBookingId, row.originalLessonDate, row.originalKind),
        target = RequestedLessonResponse(request.targetSlotId, request.targetDate, request.targetStartsAt.toLocalTime()),
        proposed = request.proposedStartsAt?.let {
            RequestedLessonResponse(checkNotNull(request.proposedSlotId), it.toLocalDate(), it.toLocalTime())
        },
        expiresAt = request.expiresAt?.atZone(WorkshopTime.ZONE)?.toInstant(),
        reason = request.reason,
        createdAt = request.createdAt,
        makeupBookingId = request.makeupBookingId,
    )
}

/** Body of the rejection of a request (RF-16). */
class RejectMakeupRequest(
    @field:Schema(description = "Why the request is rejected; required, up to 500 characters")
    val reason: String,
)

/** Body of the counter-proposal of another lesson (RF-16). */
class CounterProposeMakeupRequest(
    val proposedSlotId: Long,
    @field:Schema(type = "string", format = "date", example = "2026-12-01", description = "A date on the proposed slot's weekday")
    val proposedDate: LocalDate,
)

/** The student's payment standing next to a request: information, not a block (RN-13). */
data class RequestStandingResponse(
    val standing: PaymentStanding,
    @field:ArraySchema(schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-10"), arraySchema = Schema(description = "Months owed, oldest first; empty when up to date"))
    val owedMonths: List<YearMonth>,
)

/** The student who made the request. */
data class RequestStudentResponse(val id: Long, val name: String)

/** A request with the places left in the lesson it would book and the student's standing. */
data class MakeupRequestDetailResponse(
    val request: MakeupRequestResponse,
    val student: RequestStudentResponse,
    val freeSpots: Int,
    @field:Schema(description = "Null when the student has no monthly fee")
    val standing: RequestStandingResponse?,
)

fun MakeupRequestDetail.toResponse() = MakeupRequestDetailResponse(
    request = request.toResponse(),
    student = RequestStudentResponse(request.row.request.studentId, request.row.studentName),
    freeSpots = freeSpots,
    standing = standing?.let { RequestStandingResponse(it.standing, it.owedMonths) },
)
