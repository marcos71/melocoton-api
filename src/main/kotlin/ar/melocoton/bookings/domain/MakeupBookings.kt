package ar.melocoton.bookings.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

/** A cancellation with less than this many hours to the lesson is late (RN-08). */
private const val LATE_CANCELLATION_HOURS = 24L

/** First day a make-up can be requested for an absence: the day after the lesson (D-60). */
fun requestableFrom(lessonDate: LocalDate): LocalDate = lessonDate.plusDays(1)

/** Last day a make-up can be requested, inclusive; the month clamps to its end (RN-14, D-13). */
fun requestDeadline(lessonDate: LocalDate, absenceMaxAgeMonths: Int): LocalDate =
    lessonDate.plusMonths(absenceMaxAgeMonths.toLong())

/** RN-08: less than 24 hours until the lesson starts; exactly 24 hours is not late. */
fun isLateCancellation(lessonDate: LocalDate, slotStartTime: LocalTime, now: LocalDateTime): Boolean =
    now.plusHours(LATE_CANCELLATION_HOURS).isAfter(LocalDateTime.of(lessonDate, slotStartTime))

/** The state of a make-up right: a month's (RN-01) or an exceptional one (D-36). */
enum class MakeupEntitlementStatus { AVAILABLE, RESERVED, CONSUMED, EXPIRED }

/** A make-up booking with the date of the absence it makes up, as the entitlement rules need it. */
data class MakeupRecord(
    val bookingId: Long,
    val originalBookingId: Long,
    val originalLessonDate: LocalDate,
    val lessonDate: LocalDate,
    val status: BookingStatus,
    val lateCancellation: Boolean,
    /** True when the original is an exceptional one (D-36): the make-up never uses a month's entitlement. */
    val exceptional: Boolean = false,
) {
    /** The make-up uses the entitlement of the month of the absence, not of its own lesson (RN-01). */
    val entitlementMonth: YearMonth = YearMonth.from(originalLessonDate)
}

private val CONSUMING_STATUSES = setOf(BookingStatus.PRESENT, BookingStatus.ABSENT, BookingStatus.UNRECORDED)

internal fun MakeupRecord.statusAt(now: LocalDateTime): BookingStatus =
    effectiveStatus(status, lessonDate, now)

internal fun MakeupRecord.consumesEntitlement(now: LocalDateTime): Boolean {
    val current = statusAt(now)
    return current in CONSUMING_STATUSES || (current == BookingStatus.CANCELLED && lateCancellation)
}

/**
 * RN-01: whether [month]'s entitlement is used, reserved or available. Never EXPIRED: that is only shown (see
 * [monthEntitlementStatus]). Exceptional make-ups do not count (RF-63, D-36).
 */
fun entitlementStatusOf(month: YearMonth, makeups: Collection<MakeupRecord>, now: LocalDateTime): MakeupEntitlementStatus {
    val ofMonth = makeups.filter { !it.exceptional && it.entitlementMonth == month }
    return when {
        ofMonth.any { it.consumesEntitlement(now) } -> MakeupEntitlementStatus.CONSUMED
        ofMonth.any { it.statusAt(now) == BookingStatus.SCHEDULED } -> MakeupEntitlementStatus.RESERVED
        else -> MakeupEntitlementStatus.AVAILABLE
    }
}

/**
 * DI-147 (amended by DI-166): [entitlementStatusOf], and EXPIRED when the month is available but can no longer be
 * used: every absence of the month is past its request deadline (RN-14) and none has an open request (D-39).
 * A month with no absences expires after the deadline of its last day.
 *
 * @param absences the student's fixed absences stored as Ausente a recuperar or No recuperable (any month)
 */
fun monthEntitlementStatus(
    month: YearMonth,
    absences: Collection<Booking>,
    makeups: Collection<MakeupRecord>,
    openRequestOriginalId: Long?,
    absenceMaxAgeMonths: Int,
    now: LocalDateTime,
): MakeupEntitlementStatus {
    val base = entitlementStatusOf(month, makeups, now)
    if (base != MakeupEntitlementStatus.AVAILABLE) return base
    val today = now.toLocalDate()
    val ofMonth = absences.filter { YearMonth.from(it.lessonDate) == month }
    val expired = if (ofMonth.isEmpty()) {
        today > requestDeadline(month.atEndOfMonth(), absenceMaxAgeMonths)
    } else {
        ofMonth.none { it.id == openRequestOriginalId } &&
            ofMonth.all { today > requestDeadline(it.lessonDate, absenceMaxAgeMonths) }
    }
    return if (expired) MakeupEntitlementStatus.EXPIRED else MakeupEntitlementStatus.AVAILABLE
}

/** DI-147: the current month and the [absenceMaxAgeMonths] previous ones, newest first. */
fun entitlementMonthsShown(today: LocalDate, absenceMaxAgeMonths: Int): List<YearMonth> {
    val current = YearMonth.from(today)
    return (0..absenceMaxAgeMonths).map { current.minusMonths(it.toLong()) }
}

/** One month of the student's make-up summary (DI-147). */
data class MonthEntitlement(
    val entitlementMonth: YearMonth,
    val status: MakeupEntitlementStatus,
    val recoverableAbsences: Int,
)

/**
 * The summary of every month shown (DI-147).
 *
 * @param absences the student's fixed absences stored as Ausente a recuperar or No recuperable
 * @param openRequestOriginalId the absence with an open request, if any
 */
fun monthEntitlements(
    absences: Collection<Booking>,
    makeups: Collection<MakeupRecord>,
    openRequestOriginalId: Long?,
    absenceMaxAgeMonths: Int,
    now: LocalDateTime,
): List<MonthEntitlement> {
    val recoverableByMonth = absences
        .filter {
            effectiveAbsenceStatus(
                it.id, it.status, it.lessonDate, makeups, it.id == openRequestOriginalId, absenceMaxAgeMonths, now,
            ) == BookingStatus.ABSENT_RECOVERABLE
        }
        .groupingBy { YearMonth.from(it.lessonDate) }
        .eachCount()
    return entitlementMonthsShown(now.toLocalDate(), absenceMaxAgeMonths).map { month ->
        MonthEntitlement(
            entitlementMonth = month,
            status = monthEntitlementStatus(month, absences, makeups, openRequestOriginalId, absenceMaxAgeMonths, now),
            recoverableAbsences = recoverableByMonth[month] ?: 0,
        )
    }
}

/**
 * RN-21 for an absence: a stored Ausente recuperable reads as No recuperable when its month's entitlement is
 * consumed (D-37) or its request window passed (RN-14) with no open request or scheduled make-up protecting
 * it (D-39). Any other status is unchanged.
 */
fun effectiveAbsenceStatus(
    bookingId: Long,
    status: BookingStatus,
    lessonDate: LocalDate,
    makeups: Collection<MakeupRecord>,
    hasOpenRequest: Boolean,
    absenceMaxAgeMonths: Int,
    now: LocalDateTime,
): BookingStatus {
    if (status != BookingStatus.ABSENT_RECOVERABLE) return status
    val month = YearMonth.from(lessonDate)
    if (entitlementStatusOf(month, makeups, now) == MakeupEntitlementStatus.CONSUMED) {
        return BookingStatus.NOT_RECOVERABLE
    }
    val protected = hasOpenRequest || makeups.any {
        it.originalBookingId == bookingId && it.statusAt(now) == BookingStatus.SCHEDULED
    }
    val windowPassed = now.toLocalDate() > requestDeadline(lessonDate, absenceMaxAgeMonths)
    return if (windowPassed && !protected) BookingStatus.NOT_RECOVERABLE else status
}
