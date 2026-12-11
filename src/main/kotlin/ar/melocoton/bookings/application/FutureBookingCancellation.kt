package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.RequestCloseOutcome
import ar.melocoton.makeups.domain.RequestCloseReason
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** How many bookings of each type a cancellation took, for the answer a screen shows. */
data class CancelledBookings(val fixed: Int, val dropIn: Int, val makeup: Int) {
    val total get() = fixed + dropIn + makeup
}

/**
 * The step that a withdrawal (RF-21, RF-22), an enrollment change (RF-05) and a slot deactivation (RF-06) share:
 * cancel the future bookings the workshop takes away, return the entitlement and close the requests tied to them.
 * It is a plain helper that each use case builds with its ports; a use case never injects another one.
 * The caller holds the student and slot locks and has locked the bookings.
 */
internal class FutureBookingCancellation(
    private val bookings: BookingRepository,
    private val requests: MakeupRequestRepository,
) {

    /**
     * Cancels the [locked] bookings whose lesson has not started and saves them. The cancellation is never late
     * (RN-08), so a cancelled make-up leaves its original absence recoverable, and the absences are never touched.
     * The request of each cancelled make-up closes with it.
     *
     * @param startTimes start time of each booking's slot, by slot id
     */
    fun cancel(
        locked: List<Booking>,
        startTimes: Map<Long, LocalTime>,
        reason: CancellationReason,
        now: LocalDateTime,
        at: Instant,
    ): CancelledBookings {
        val cancelled = locked.filter { it.cancelFor(reason, startTimes.getValue(it.slotId), now) }
        bookings.saveAll(cancelled)
        cancelled.filter { it.type == BookingType.MAKEUP }.forEach { closeRequestOf(it, at) }
        return CancelledBookings(
            fixed = cancelled.count { it.type == BookingType.FIXED },
            dropIn = cancelled.count { it.type == BookingType.DROP_IN },
            makeup = cancelled.count { it.type == BookingType.MAKEUP },
        )
    }

    /**
     * Closes the student's open make-up request, or only if it [onlyTargeting] that slot, or only if its lesson is on
     * or after [onlyFrom] (a scheduled withdrawal keeps the requests before its date, DI-187). A request already due
     * is saved as expired (RN-21) but not counted. Returns whether a request was closed for [reason].
     * With [onlyOn] it closes only the request that would book a lesson on that date (a lesson closure, RF-51).
     */
    fun closeOpenRequest(
        studentId: Long,
        reason: RequestCloseReason,
        now: LocalDateTime,
        at: Instant,
        onlyTargeting: Long? = null,
        onlyFrom: LocalDate? = null,
        onlyOn: LocalDate? = null,
    ): Boolean {
        val request = requests.lockOpenByStudent(studentId) ?: return false
        if (onlyTargeting != null && !request.targets(onlyTargeting)) return false
        if (onlyFrom != null && request.lessonToBook.date < onlyFrom) return false
        if (onlyOn != null && request.lessonToBook.date != onlyOn) return false
        val outcome = request.closeFor(reason, at, now)
        if (outcome != RequestCloseOutcome.NOT_OPEN) requests.save(request)
        return outcome == RequestCloseOutcome.CLOSED
    }

    private fun closeRequestOf(makeup: Booking, at: Instant) {
        val request = requests.lockByMakeupBookingId(makeup.id) ?: return
        request.closeBecauseBookingCancelled(at)
        requests.save(request)
    }
}
