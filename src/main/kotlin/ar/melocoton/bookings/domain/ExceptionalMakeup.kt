package ar.melocoton.bookings.domain

import java.time.LocalDate
import java.time.LocalDateTime

/** What a make-up candidate is: an absence, or a closed lesson with an exceptional make-up (DI-141, RF-63). */
enum class MakeupCandidateKind { ABSENCE, EXCEPTIONAL }

/** DI-141, DI-215: EXCEPTIONAL for an exceptional original, ABSENCE for any other. */
fun makeupCandidateKind(type: BookingType, cancellationReason: CancellationReason?): MakeupCandidateKind =
    if (isExceptionalOriginal(type, cancellationReason)) MakeupCandidateKind.EXCEPTIONAL else MakeupCandidateKind.ABSENCE

/**
 * D-36, DI-215: a fixed booking cancelled by a workshop closure is an exceptional original. Only a closure
 * gives a fixed booking that reason (DI-213), and the reason stays when the booking becomes Made up.
 */
fun isExceptionalOriginal(type: BookingType, cancellationReason: CancellationReason?): Boolean =
    type == BookingType.FIXED && cancellationReason == CancellationReason.WORKSHOP_CLOSURE

val Booking.isExceptionalOriginal: Boolean get() = isExceptionalOriginal(type, cancellationReason)

/** CONSUMED or RESERVED by the make-ups of the closed booking, or null when neither applies. */
private fun exceptionalMakeupUse(
    bookingId: Long,
    status: BookingStatus,
    makeups: Collection<MakeupRecord>,
    now: LocalDateTime,
): MakeupEntitlementStatus? {
    val ofBooking = makeups.filter { it.originalBookingId == bookingId }
    return when {
        status == BookingStatus.MADE_UP || ofBooking.any { it.consumesEntitlement(now) } -> MakeupEntitlementStatus.CONSUMED
        ofBooking.any { it.statusAt(now) == BookingStatus.SCHEDULED } -> MakeupEntitlementStatus.RESERVED
        else -> null
    }
}

/**
 * RF-63: the state of the exceptional make-up of a closed lesson. It is independent of any month's entitlement.
 * Make-ups are read at [now] (RN-21), so a past make-up left unrecorded already counts as consumed.
 *
 * Returned to the student (AVAILABLE again) after a cancellation with 24 hours or more, or one on the workshop's
 * side (DI-202). EXPIRED mirrors D-39: past the deadline with no open request.
 *
 * @param makeups every make-up booking of the student; only those of [bookingId] count
 * @param hasOpenRequest the student has an open request for this closed booking
 */
fun exceptionalMakeupStatus(
    bookingId: Long,
    status: BookingStatus,
    lessonDate: LocalDate,
    makeups: Collection<MakeupRecord>,
    hasOpenRequest: Boolean,
    absenceMaxAgeMonths: Int,
    now: LocalDateTime,
): MakeupEntitlementStatus =
    exceptionalMakeupUse(bookingId, status, makeups, now) ?: when {
        !hasOpenRequest && now.toLocalDate() > requestDeadline(lessonDate, absenceMaxAgeMonths) -> MakeupEntitlementStatus.EXPIRED
        else -> MakeupEntitlementStatus.AVAILABLE
    }

/**
 * DI-217: the state of an exceptional make-up that is still on offer, or null when it was consumed or has
 * expired, so it is not listed.
 */
fun exceptionalCandidateStatus(
    bookingId: Long,
    status: BookingStatus,
    lessonDate: LocalDate,
    makeups: Collection<MakeupRecord>,
    hasOpenRequest: Boolean,
    absenceMaxAgeMonths: Int,
    now: LocalDateTime,
): MakeupEntitlementStatus? =
    exceptionalMakeupStatus(bookingId, status, lessonDate, makeups, hasOpenRequest, absenceMaxAgeMonths, now)
        .takeIf { it == MakeupEntitlementStatus.AVAILABLE || it == MakeupEntitlementStatus.RESERVED }

/**
 * RF-13, RF-63: the last day to request a make-up, shown only while one can still be requested: an absence that
 * is recoverable, or an exceptional original that is Cancelled with its make-up AVAILABLE. Null otherwise.
 *
 * @param status the effective status of the booking (RN-21)
 */
fun visibleRequestDeadline(
    bookingId: Long,
    type: BookingType,
    cancellationReason: CancellationReason?,
    status: BookingStatus,
    lessonDate: LocalDate,
    makeups: Collection<MakeupRecord>,
    hasOpenRequest: Boolean,
    absenceMaxAgeMonths: Int,
    now: LocalDateTime,
): LocalDate? {
    val exceptionalAvailable = isExceptionalOriginal(type, cancellationReason) &&
        status == BookingStatus.CANCELLED &&
        exceptionalMakeupStatus(bookingId, status, lessonDate, makeups, hasOpenRequest, absenceMaxAgeMonths, now) ==
        MakeupEntitlementStatus.AVAILABLE
    return if (status == BookingStatus.ABSENT_RECOVERABLE || exceptionalAvailable) {
        requestDeadline(lessonDate, absenceMaxAgeMonths)
    } else {
        null
    }
}

/**
 * CU-07 1a: whether [original] can start a make-up request. An absence must be a fixed Ausente recuperable;
 * an exceptional original must be Cancelled with no make-up scheduled or consumed (the same rule as
 * [exceptionalMakeupStatus]). Expiry is deliberately not evaluated: an expired exceptional passes, so the
 * window check reports it as absence_expired.
 */
fun canStartMakeupRequest(original: Booking, makeups: Collection<MakeupRecord>, now: LocalDateTime): Boolean {
    if (!original.isExceptionalOriginal) {
        return original.type == BookingType.FIXED && original.status == BookingStatus.ABSENT_RECOVERABLE
    }
    return original.status == BookingStatus.CANCELLED &&
        exceptionalMakeupUse(original.id, original.status, makeups, now) == null
}

/**
 * First day a make-up can be requested: the day of the closure for an exceptional original (DI-216; D-60 does
 * not apply), the day after the lesson for an absence.
 *
 * @param closure the closure of the lesson; required for an exceptional original
 */
fun makeupRequestableFrom(original: Booking, closure: LessonClosure?): LocalDate =
    if (original.isExceptionalOriginal) checkNotNull(closure) { "Exceptional booking ${original.id} has no closure" }.closedOn
    else requestableFrom(original.lessonDate)
