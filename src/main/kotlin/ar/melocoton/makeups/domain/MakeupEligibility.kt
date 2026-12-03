package ar.melocoton.makeups.domain

import java.time.LocalDate
import java.time.YearMonth

/**
 * An absence a student wants to recover (CU-07). The use case fills it: [recoverable] is true for a FIXED
 * booking stored as ABSENT_RECOVERABLE, and the dates come from the RN-14 window functions of `bookings`.
 */
data class AbsenceToRecover(
    val bookingId: Long,
    val recoverable: Boolean,
    val requestableFrom: LocalDate,
    val requestDeadline: LocalDate,
)

/**
 * Throws the first rule that forbids requesting a make-up for [absence] (RF-14, RF-15). The order is part of
 * the contract (CU-07 1a, 1b, 2a, 3a, 3b): recoverable, window opened, arrears, window closed, entitlement,
 * open request.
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
        !entitlementAvailable -> throw EntitlementUsed()
        hasOpenRequest -> throw OpenRequestExists()
    }
}
