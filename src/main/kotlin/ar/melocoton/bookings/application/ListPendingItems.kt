package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.PendingItems
import ar.melocoton.bookings.application.port.PendingItemsQueries
import ar.melocoton.bookings.domain.lastClosedLessonDate
import ar.melocoton.bookings.domain.unrecordedLookbackStart
import ar.melocoton.shared.domain.WorkshopTime
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * The Pendientes screen: the bookings whose attendance was never recorded in the last 30 days (DI-94, DI-95).
 * A scheduled booking whose window has closed counts without waiting for the close-attendance job (RN-21).
 * Iterations 6 and 7 add the makeup and withdrawal request groups, visible to the lead teacher only (DI-96);
 * the method will then take the caller's role.
 */
@Service
class ListPendingItems(
    private val queries: PendingItemsQueries,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): PendingItems {
        val now = WorkshopTime.now(clock)
        val unrecorded = queries.findUnrecordedBookings(
            fromDate = unrecordedLookbackStart(now.toLocalDate()),
            lastClosedDate = lastClosedLessonDate(now),
        )
        return PendingItems(unrecorded)
    }
}
