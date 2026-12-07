package ar.melocoton.students.application

import ar.melocoton.bookings.application.CancelledBookings
import ar.melocoton.bookings.application.FutureBookingCancellation
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.RequestCloseReason
import ar.melocoton.slots.application.port.SlotRepository
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * The cancellation step that an immediate withdrawal (RF-21), the scheduling of one (DI-187) and the job that applies
 * it (RN-21) share. A plain helper that each use case builds with its ports (DI-181); a use case never injects another.
 * The caller holds the student lock.
 */
internal class StudentWithdrawalSteps(
    private val bookings: BookingRepository,
    private val slots: SlotRepository,
    makeupRequests: MakeupRequestRepository,
) {
    private val cancellation = FutureBookingCancellation(bookings, makeupRequests)

    /**
     * Locks the slots of the student's scheduled bookings from [fromDate] (ascending id), then the bookings, cancels
     * them with reason WITHDRAWAL and closes the open make-up request, only when its lesson is on or after
     * [requestsFrom] if that is given. Returns what it cancelled and how many requests it closed.
     */
    fun cancelFrom(studentId: Long, fromDate: LocalDate, requestsFrom: LocalDate?, now: LocalDateTime, at: Instant): Pair<CancelledBookings, Int> {
        val slotIds = bookings.findScheduledSlotIds(studentId, fromDate).sorted()
        val startTimes = slotIds.associateWith { checkNotNull(slots.lockById(it)) { "Slot $it of a booking disappeared" }.startTime }
        val locked = bookings.lockScheduledByStudent(studentId, fromDate, BookingType.entries.toSet())
        val cancelled = cancellation.cancel(locked, startTimes, CancellationReason.WITHDRAWAL, now, at)
        val closedRequest = cancellation.closeOpenRequest(studentId, RequestCloseReason.WITHDRAWAL, now, at, onlyFrom = requestsFrom)
        return cancelled to if (closedRequest) 1 else 0
    }
}
