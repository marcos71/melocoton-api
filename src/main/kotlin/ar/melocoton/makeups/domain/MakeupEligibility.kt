package ar.melocoton.makeups.domain

import java.time.LocalDate
import java.time.YearMonth

/**
 * An absence, or the closed lesson of an exceptional make-up (RF-63, DI-202), a student wants to recover (CU-07).
 * The use case fills it: [recoverable] is true for a FIXED booking stored as ABSENT_RECOVERABLE, or for a closed
 * one with its exceptional make-up still free, and the dates come from the window functions of `bookings`.
 *
 * @param exceptional the closed-lesson case: no month's entitlement applies to it (RN-17, D-36)
 */
data class AbsenceToRecover(
    val bookingId: Long,
    val recoverable: Boolean,
    val requestableFrom: LocalDate,
    val requestDeadline: LocalDate,
    val exceptional: Boolean = false,
)

/**
 * Throws the first rule that forbids requesting a make-up for [absence] (RF-14, RF-15). The order is part of
 * the contract (CU-07 1a, 1b, 2a, 3a, 3b): recoverable, window opened, arrears, window closed, entitlement,
 * open request. An exceptional make-up skips the entitlement check (RF-63) and keeps the rest.
 */
fun requireRequestable(
    absence: AbsenceToRecover,
    owedMonths: List<YearMonth>,
    entitlementAvailable: Boolean,
    hasOpenRequest: Boolean,
    today: LocalDate,
) {
    when {
        !absence.recoverable -> throw AbsenceNotRecoverable()
        today < absence.requestableFrom -> throw AbsenceTooRecent()
        owedMonths.isNotEmpty() -> throw InArrears(owedMonths)
        today > absence.requestDeadline -> throw AbsenceExpired()
        !absence.exceptional && !entitlementAvailable -> throw EntitlementUsed()
        hasOpenRequest -> throw OpenRequestExists()
    }
}
