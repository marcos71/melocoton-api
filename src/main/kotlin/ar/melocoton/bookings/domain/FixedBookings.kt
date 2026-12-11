package ar.melocoton.bookings.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/** Rolling window of fixed bookings (DI-42, RF-64). */
object RollingWindow {

    /**
     * Last day covered: the last day of the month that contains `today + horizonDays`.
     * For example, on 2026-11-19 with a horizon of 60 days it is 2027-01-31.
     */
    fun endDate(today: LocalDate, horizonDays: Int): LocalDate {
        val horizon = today.plusDays(horizonDays.toLong())
        return horizon.withDayOfMonth(horizon.lengthOfMonth())
    }
}

/** Cancellations that leave their date free for a new fixed booking: the workshop took it away, not the student. */
private val REGENERABLE_CANCELLATIONS = setOf(CancellationReason.ENROLLMENT_CHANGE, CancellationReason.WITHDRAWAL)

/**
 * Dates on which a student with a fixed slot still needs a fixed booking (RF-08, RF-64, DI-42).
 * One per weekday of the slot from today to [windowEnd], on or after [monthlyStartDate], for lessons
 * that have not started. A date is skipped when the student already has a booking in it in any state,
 * except one cancelled by an enrollment change or a withdrawal: coming back to a previous slot, undoing a scheduled
 * withdrawal (DI-187) or reactivating the student generates it again. A date the workshop closed gets none (DI-198).
 *
 * @param now in the workshop's time zone
 * @param existing the student's bookings in this slot from today on
 * @param closedDates the dates of this slot that are closed (RF-51)
 */
fun fixedBookingDates(
    slotDay: DayOfWeek,
    slotStartTime: LocalTime,
    monthlyStartDate: LocalDate,
    now: LocalDateTime,
    windowEnd: LocalDate,
    existing: Collection<ExistingBooking>,
    closedDates: Set<LocalDate>,
): List<LocalDate> {
    val from = maxOf(firstUnstartedLessonDate(slotStartTime, now), monthlyStartDate)
    val taken = existing
        .filterNot { it.status == BookingStatus.CANCELLED && it.cancellationReason in REGENERABLE_CANCELLATIONS }
        .map { it.lessonDate }
        .toSet()
    return generateSequence(from.with(TemporalAdjusters.nextOrSame(slotDay))) { it.plusWeeks(1) }
        .takeWhile { !it.isAfter(windowEnd) }
        .filter { it !in taken && it !in closedDates }
        .toList()
}

/**
 * DI-165, RN-18: the dates in [from]..[until] on which the student will get a fixed booking that does not
 * exist yet, by the same rule the rolling window applies (see [fixedBookingDates]). A make-up must not land on them.
 */
fun projectedFixedLessonDates(
    slotDay: DayOfWeek,
    slotStartTime: LocalTime,
    monthlyStartDate: LocalDate,
    now: LocalDateTime,
    from: LocalDate,
    until: LocalDate,
    existing: Collection<ExistingBooking>,
    closedDates: Set<LocalDate>,
): Set<LocalDate> =
    fixedBookingDates(slotDay, slotStartTime, monthlyStartDate, now, windowEnd = until, existing, closedDates)
        .filter { it >= from }
        .toSet()
