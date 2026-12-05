package ar.melocoton.students.infrastructure.web

import ar.melocoton.bookings.application.CancelledBookings
import ar.melocoton.students.application.OpenMakeupRequestSummary
import ar.melocoton.students.application.Withdrawal
import ar.melocoton.students.application.WithdrawalImpact
import ar.melocoton.students.application.WithdrawalRequestView
import ar.melocoton.students.application.port.UnfinishedPiece
import ar.melocoton.students.domain.WithdrawalRequestStatus
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/** What withdrawing a student would do (CU-11 2a to 2c). The bookings are the scheduled ones whose lesson has not started. */
data class WithdrawalImpactResponse(
    val studentId: Long,
    val name: String,
    val fixedSlot: FixedSlotResponse?,
    val fixedBookings: List<UpcomingLessonResponse>,
    val dropInBookings: List<UpcomingLessonResponse>,
    val makeupBookings: List<UpcomingLessonResponse>,
    val openMakeupRequest: OpenMakeupRequestResponse?,
    @field:Schema(description = "Pieces that are not Finished and not voided: they stay in the workshop (RN-09)")
    val unfinishedPieces: List<UnfinishedPieceResponse>,
    @field:ArraySchema(schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-10"), arraySchema = Schema(description = "Months owed, oldest first"))
    val owedMonths: List<YearMonth>,
    @field:Schema(description = "Whether the current month's fee is already paid (CU-11 2c)")
    val currentMonthPaid: Boolean,
    @field:Schema(description = "The pending withdrawal request of the student, when there is one")
    val pendingWithdrawalRequestId: Long?,
)

data class OpenMakeupRequestResponse(
    val requestId: Long,
    val slotId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
)

data class UnfinishedPieceResponse(val id: Long, val name: String, val status: String)

/** How many bookings of each kind and how many make-up requests a withdrawal or an enrollment change cancelled. */
data class CancelledResponse(
    val fixedBookings: Int,
    val dropInBookings: Int,
    val makeupBookings: Int,
    val makeupRequests: Int,
)

/** The student as it is after the withdrawal, and what it cancelled. */
data class WithdrawalResultResponse(val student: StudentProfileResponse, val cancelled: CancelledResponse)

/** The request that was applied, and what it cancelled. */
data class AppliedWithdrawalResponse(val request: WithdrawalRequestResponse, val cancelled: CancelledResponse)

data class WithdrawalStudentResponse(val id: Long, val name: String, val phone: String)

/** A withdrawal request with its student; the impact is only there while the request is pending. */
data class WithdrawalRequestDetailResponse(
    val id: Long,
    val status: WithdrawalRequestStatus,
    val reason: String?,
    val createdAt: Instant,
    val resolvedAt: Instant?,
    val student: WithdrawalStudentResponse,
    val impact: WithdrawalImpactResponse?,
)

fun CancelledBookings.toResponse(closedMakeupRequests: Int) = CancelledResponse(
    fixedBookings = fixed, dropInBookings = dropIn, makeupBookings = makeup, makeupRequests = closedMakeupRequests,
)

fun Withdrawal.toResponse() = WithdrawalResultResponse(student.toResponse(), cancelled.toResponse(closedMakeupRequests))

fun Withdrawal.toAppliedResponse() = AppliedWithdrawalResponse(
    request = checkNotNull(request) { "An applied request always has a request" }.toResponse(),
    cancelled = cancelled.toResponse(closedMakeupRequests),
)

fun OpenMakeupRequestSummary.toResponse() = OpenMakeupRequestResponse(requestId, slotId, lessonDate)

private fun UnfinishedPiece.toResponse() = UnfinishedPieceResponse(id, name, status.name)

fun WithdrawalImpact.toResponse() = WithdrawalImpactResponse(
    studentId = studentId,
    name = name,
    fixedSlot = fixedSlot?.toResponse(),
    fixedBookings = fixedBookings.map { it.toResponse() },
    dropInBookings = dropInBookings.map { it.toResponse() },
    makeupBookings = makeupBookings.map { it.toResponse() },
    openMakeupRequest = openMakeupRequest?.toResponse(),
    unfinishedPieces = unfinishedPieces.map { it.toResponse() },
    owedMonths = owedMonths,
    currentMonthPaid = currentMonthPaid,
    pendingWithdrawalRequestId = pendingWithdrawalRequestId,
)

fun WithdrawalRequestView.toResponse() = WithdrawalRequestDetailResponse(
    id = detail.request.id,
    status = detail.request.status,
    reason = detail.request.reason,
    createdAt = detail.request.createdAt,
    resolvedAt = detail.request.resolvedAt,
    student = WithdrawalStudentResponse(detail.request.studentId, detail.request.studentName, detail.studentPhone),
    impact = impact?.toResponse(),
)
