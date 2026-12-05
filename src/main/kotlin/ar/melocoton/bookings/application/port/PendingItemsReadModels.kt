package ar.melocoton.bookings.application.port

import ar.melocoton.makeups.application.port.MakeupRequestRow
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.students.application.port.WithdrawalRequestRow
import java.time.LocalDate
import java.time.LocalTime

/** A booking whose attendance was never recorded, with its lesson and student, as the query returns it (DI-94). */
data class UnrecordedBookingRow(
    val bookingId: Long,
    val lessonDate: LocalDate,
    val slotId: Long,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val studentId: Long,
    val studentName: String,
    val studentPhone: String,
)

/** A pending make-up request with the payment standing of its student (DI-154). */
data class PendingMakeupRequest(val request: MakeupRequestRow, val paymentStanding: PaymentStanding?)

/** A pending withdrawal request with the payment standing of its student, so the teacher sees what they owe (DI-96). */
data class PendingWithdrawalRequest(val row: WithdrawalRequestRow, val paymentStanding: PaymentStanding?)

/**
 * The Pendientes read. Each group is a named property so later groups can be added beside it (DI-96).
 * [makeupRequests] and [withdrawalRequests] are empty for the assistant teacher (DI-154, DI-96).
 */
data class PendingItems(
    val unrecordedBookings: List<UnrecordedBookingRow>,
    val makeupRequests: List<PendingMakeupRequest> = emptyList(),
    val withdrawalRequests: List<PendingWithdrawalRequest> = emptyList(),
) {
    val total: Int get() = unrecordedBookings.size + makeupRequests.size + withdrawalRequests.size
}
