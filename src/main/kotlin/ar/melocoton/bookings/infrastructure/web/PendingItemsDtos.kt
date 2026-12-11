package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.application.port.PendingItems
import ar.melocoton.bookings.application.port.PendingMakeupRequest
import ar.melocoton.bookings.application.port.PendingWithdrawalRequest
import ar.melocoton.bookings.application.port.UnrecordedBookingRow
import ar.melocoton.bookings.domain.MakeupCandidateKind
import ar.melocoton.payments.domain.PaymentStanding
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/**
 * The Pendientes screen (DI-94). Each group is a named property; the make-up requests are the lead teacher's
 * and come empty for the assistant teacher (DI-96, DI-154).
 */
data class PendingItemsResponse(
    @field:Schema(description = "Sum of the counts of the groups present; the number of the Pendientes badge")
    val total: Int,
    val unrecordedBookings: UnrecordedBookingsGroup,
    @field:Schema(description = "Make-up requests waiting for the lead teacher; always empty for the assistant teacher (DI-154)")
    val makeupRequests: MakeupRequestsGroup,
    @field:Schema(description = "Withdrawal requests waiting for the lead teacher, oldest first; always empty for the assistant teacher (DI-96)")
    val withdrawalRequests: WithdrawalRequestsGroup,
)

data class WithdrawalRequestsGroup(
    val count: Int,
    val items: List<PendingWithdrawalRequestItem>,
)

data class PendingWithdrawalRequestItem(
    val id: Long,
    val studentId: Long,
    val studentName: String,
    val createdAt: Instant,
    val reason: String?,
    @field:Schema(description = "Information only; null when the student has no monthly fee")
    val paymentStanding: PaymentStanding?,
)

data class UnrecordedBookingsGroup(
    val count: Int,
    @field:Schema(description = "Lessons of the last 30 days without attendance, newest first (DI-95)")
    val items: List<UnrecordedBookingItem>,
)

data class UnrecordedBookingItem(
    val bookingId: Long,
    @field:Schema(type = "string", format = "date", example = "2026-11-18")
    val lessonDate: LocalDate,
    val slotId: Long,
    @field:Schema(type = "string", example = "18:00", description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = "20:00", description = "HH:mm")
    val endTime: LocalTime,
    val student: StudentContactResponse,
)

data class MakeupRequestsGroup(
    val count: Int,
    @field:Schema(description = "Effectively pending requests, the soonest requested lesson first (DI-140)")
    val items: List<PendingMakeupRequestItem>,
)

data class PendingRequestStudent(val id: Long, val name: String)

data class PendingRequestOriginal(
    val bookingId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(description = "EXCEPTIONAL when the original is a lesson closed by the workshop (RF-63)")
    val kind: MakeupCandidateKind,
)

data class PendingRequestTarget(
    val slotId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    @field:Schema(type = "string", example = "18:00", description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = "20:00", description = "HH:mm")
    val endTime: LocalTime,
)

data class PendingMakeupRequestItem(
    val id: Long,
    val student: PendingRequestStudent,
    val createdAt: Instant,
    val original: PendingRequestOriginal,
    val target: PendingRequestTarget,
    @field:Schema(description = "Information only (RN-13); null when the student has no monthly fee")
    val paymentStanding: PaymentStanding?,
)

fun PendingItems.toResponse() = PendingItemsResponse(
    total = total,
    unrecordedBookings = UnrecordedBookingsGroup(unrecordedBookings.size, unrecordedBookings.map { it.toItem() }),
    makeupRequests = MakeupRequestsGroup(makeupRequests.size, makeupRequests.map { it.toItem() }),
    withdrawalRequests = WithdrawalRequestsGroup(withdrawalRequests.size, withdrawalRequests.map { it.toItem() }),
)

private fun PendingWithdrawalRequest.toItem() = PendingWithdrawalRequestItem(
    id = row.id,
    studentId = row.studentId,
    studentName = row.studentName,
    createdAt = row.createdAt,
    reason = row.reason,
    paymentStanding = paymentStanding,
)

private fun UnrecordedBookingRow.toItem() = UnrecordedBookingItem(
    bookingId = bookingId,
    lessonDate = lessonDate,
    slotId = slotId,
    startTime = startTime,
    endTime = endTime,
    student = StudentContactResponse(studentId, studentName, studentPhone),
)

private fun PendingMakeupRequest.toItem(): PendingMakeupRequestItem {
    val row = request
    val stored = row.request
    return PendingMakeupRequestItem(
        id = stored.id,
        student = PendingRequestStudent(stored.studentId, row.studentName),
        createdAt = stored.createdAt,
        original = PendingRequestOriginal(stored.originalBookingId, row.originalLessonDate, row.originalKind),
        target = PendingRequestTarget(
            stored.targetSlotId, stored.targetDate, stored.targetStartsAt.toLocalTime(), row.targetEndTime,
        ),
        paymentStanding = paymentStanding,
    )
}
