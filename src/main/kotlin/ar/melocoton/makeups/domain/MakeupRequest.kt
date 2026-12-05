package ar.melocoton.makeups.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

const val MAX_REJECTION_REASON_LENGTH = 500

enum class MakeupRequestStatus { PENDING, COUNTER_PROPOSED, APPROVED, REJECTED, CANCELLED }

enum class RequestCloseReason {
    EXPIRED, WITHDRAWAL, WORKSHOP_CLOSURE, ENROLLMENT_CHANGE, SLOT_DEACTIVATED, BOOKING_CANCELLED, REJECTION,
    CANCELLATION, TARGET_UNAVAILABLE,
}

/** What [MakeupRequest.closeFor] did: closed it for the workshop's reason, found it already due, or found it resolved. */
enum class RequestCloseOutcome { CLOSED, EXPIRED, NOT_OPEN }

/** The lesson a request would book: the target while pending, the teacher's proposal once counter-proposed. */
data class LessonToBook(val slotId: Long, val date: LocalDate, val startsAt: LocalDateTime)

/**
 * A student's request to recover an absence in another lesson (RN-07, RN-18, RN-19). Every action works on the
 * effective status at `now` (RN-21): a request that is due has already expired, even if nobody persisted it yet.
 */
class MakeupRequest(
    val id: Long,
    val studentId: Long,
    val originalBookingId: Long,
    val targetSlotId: Long,
    val targetDate: LocalDate,
    val targetStartsAt: LocalDateTime,
    status: MakeupRequestStatus,
    closeReason: RequestCloseReason?,
    reason: String?,
    val createdBy: Long,
    val createdAt: Instant,
    resolvedBy: Long?,
    resolvedAt: Instant?,
    proposedSlotId: Long?,
    proposedDate: LocalDate?,
    proposedStartsAt: LocalDateTime?,
    expiresAt: LocalDateTime?,
    makeupBookingId: Long?,
) {
    var status = status
        private set
    var closeReason = closeReason
        private set
    var reason = reason
        private set
    var resolvedBy = resolvedBy
        private set
    var resolvedAt = resolvedAt
        private set
    var proposedSlotId = proposedSlotId
        private set
    var proposedDate = proposedDate
        private set
    var proposedStartsAt = proposedStartsAt
        private set
    var expiresAt = expiresAt
        private set
    var makeupBookingId = makeupBookingId
        private set

    val lessonToBook: LessonToBook
        get() = when (status) {
            MakeupRequestStatus.COUNTER_PROPOSED -> LessonToBook(
                requireNotNull(proposedSlotId), requireNotNull(proposedDate), requireNotNull(proposedStartsAt),
            )
            else -> LessonToBook(targetSlotId, targetDate, targetStartsAt)
        }

    fun effectiveStatus(now: LocalDateTime): MakeupRequestStatus =
        if (isDue(now)) MakeupRequestStatus.CANCELLED else status

    fun effectiveCloseReason(now: LocalDateTime): RequestCloseReason? =
        if (isDue(now)) RequestCloseReason.EXPIRED else closeReason

    fun isOpen(now: LocalDateTime): Boolean =
        effectiveStatus(now).let { it == MakeupRequestStatus.PENDING || it == MakeupRequestStatus.COUNTER_PROPOSED }

    /** Persists the expiry that [effectiveStatus] already shows; true when something changed (RN-21). */
    fun expireIfDue(now: LocalDateTime, at: Instant): Boolean {
        if (!isDue(now)) return false
        close(MakeupRequestStatus.CANCELLED, RequestCloseReason.EXPIRED, by = null, at = at)
        return true
    }

    /** Whether the lesson this request would book is in [slotId]: the target while pending, the proposal once counter-proposed. */
    fun targets(slotId: Long): Boolean = lessonToBook.slotId == slotId

    fun requireOwnedBy(studentId: Long) {
        if (this.studentId != studentId) throw RequestNotOwned()
    }

    fun approve(by: Long, at: Instant, now: LocalDateTime) {
        requirePending(now)
        close(MakeupRequestStatus.APPROVED, closeReason = null, by = by, at = at)
    }

    fun reject(reason: String, by: Long, at: Instant, now: LocalDateTime) {
        val trimmed = reason.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_REJECTION_REASON_LENGTH) throw InvalidRejectionReason()
        requirePending(now)
        close(MakeupRequestStatus.REJECTED, RequestCloseReason.REJECTION, by, at)
        this.reason = trimmed
    }

    /** The teacher offers another lesson; it expires at the earlier of the TTL and the proposed lesson start (RN-19). */
    fun counterPropose(
        slotId: Long,
        date: LocalDate,
        startsAt: LocalDateTime,
        ttlHours: Long,
        by: Long,
        at: Instant,
        now: LocalDateTime,
    ) {
        requirePending(now)
        status = MakeupRequestStatus.COUNTER_PROPOSED
        proposedSlotId = slotId
        proposedDate = date
        proposedStartsAt = startsAt
        expiresAt = minOf(now.plusHours(ttlHours), startsAt)
        resolvedBy = by
        resolvedAt = at
    }

    /**
     * The student answers yes (DI-142). Capacity is not an input: a full lesson is still accepted. When the
     * proposed lesson is no longer valid the request closes as TARGET_UNAVAILABLE; returns whether it was approved.
     */
    fun accept(lessonValid: Boolean, by: Long, at: Instant, now: LocalDateTime): Boolean {
        requireAnswerable(now)
        if (!lessonValid) {
            close(MakeupRequestStatus.CANCELLED, RequestCloseReason.TARGET_UNAVAILABLE, by, at)
            return false
        }
        close(MakeupRequestStatus.APPROVED, closeReason = null, by = by, at = at)
        return true
    }

    fun rejectCounterProposal(by: Long, at: Instant, now: LocalDateTime) {
        requireAnswerable(now)
        close(MakeupRequestStatus.REJECTED, RequestCloseReason.REJECTION, by, at)
    }

    fun cancel(by: Long, at: Instant, now: LocalDateTime) {
        requirePending(now)
        close(MakeupRequestStatus.CANCELLED, RequestCloseReason.CANCELLATION, by, at)
    }

    /**
     * The workshop closes an open request: the student withdrew, changed type, or the slot was deactivated or
     * closed. A request that is already due is stored as expired, which is its effective truth (RN-21).
     *
     * @return [RequestCloseOutcome.CLOSED] or [RequestCloseOutcome.EXPIRED] when the request changed and has to be
     *   saved; [RequestCloseOutcome.NOT_OPEN] when it was already resolved and nothing changed
     */
    fun closeFor(reason: RequestCloseReason, at: Instant, now: LocalDateTime): RequestCloseOutcome {
        require(reason in WORKSHOP_SIDE_REASONS) { "$reason is not a reason the workshop closes a request for" }
        if (expireIfDue(now, at)) return RequestCloseOutcome.EXPIRED
        if (!isOpen(now)) return RequestCloseOutcome.NOT_OPEN
        close(MakeupRequestStatus.CANCELLED, reason, by = null, at = at)
        return RequestCloseOutcome.CLOSED
    }

    /** The make-up booking of an approved request was cancelled, so the request closes with it. */
    fun closeBecauseBookingCancelled(at: Instant) {
        if (status != MakeupRequestStatus.APPROVED) throw MakeupRequestStatusConflict(ALREADY_RESOLVED_MESSAGE)
        close(MakeupRequestStatus.CANCELLED, RequestCloseReason.BOOKING_CANCELLED, by = null, at = at)
    }

    fun attachMakeupBooking(bookingId: Long) {
        if (status != MakeupRequestStatus.APPROVED) throw MakeupRequestStatusConflict(ALREADY_RESOLVED_MESSAGE)
        makeupBookingId = bookingId
    }

    private fun isDue(now: LocalDateTime): Boolean = when (status) {
        MakeupRequestStatus.PENDING -> now >= targetStartsAt
        MakeupRequestStatus.COUNTER_PROPOSED -> expiresAt?.let { now >= it } ?: false
        else -> false
    }

    private fun requirePending(now: LocalDateTime) {
        val effective = effectiveStatus(now)
        if (effective != MakeupRequestStatus.PENDING) throw statusConflict(effective, now)
    }

    private fun requireAnswerable(now: LocalDateTime) {
        val effective = effectiveStatus(now)
        if (effective == MakeupRequestStatus.COUNTER_PROPOSED) return
        if (status == MakeupRequestStatus.COUNTER_PROPOSED) throw CounterProposalExpired()
        throw statusConflict(effective, now)
    }

    private fun statusConflict(effective: MakeupRequestStatus, now: LocalDateTime) = MakeupRequestStatusConflict(
        when {
            effective == MakeupRequestStatus.COUNTER_PROPOSED -> AWAITING_STUDENT_MESSAGE
            effectiveCloseReason(now) == RequestCloseReason.EXPIRED -> EXPIRED_MESSAGE
            effective == MakeupRequestStatus.PENDING -> NO_COUNTER_PROPOSAL_MESSAGE
            else -> ALREADY_RESOLVED_MESSAGE
        },
    )

    private fun close(newStatus: MakeupRequestStatus, closeReason: RequestCloseReason?, by: Long?, at: Instant) {
        status = newStatus
        this.closeReason = closeReason
        resolvedBy = by
        resolvedAt = at
    }

    private companion object {
        val WORKSHOP_SIDE_REASONS = setOf(
            RequestCloseReason.WITHDRAWAL,
            RequestCloseReason.ENROLLMENT_CHANGE,
            RequestCloseReason.SLOT_DEACTIVATED,
            RequestCloseReason.WORKSHOP_CLOSURE,
        )
        const val EXPIRED_MESSAGE = "La solicitud venció."
        const val ALREADY_RESOLVED_MESSAGE = "La solicitud ya fue resuelta."
        const val AWAITING_STUDENT_MESSAGE = "La solicitud tiene una contrapropuesta que espera la respuesta del alumno."
        const val NO_COUNTER_PROPOSAL_MESSAGE = "La solicitud no tiene una contrapropuesta."
    }
}
