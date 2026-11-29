package ar.melocoton.bookings.application.port

import java.time.LocalDate

/** Output port for the reads that compose the Pendientes screen (DI-21, DI-60). */
interface PendingItemsQueries {

    /**
     * Bookings whose lesson date is between [fromDate] and [lastClosedDate], both inclusive, and that are
     * stored as UNRECORDED or as SCHEDULED. In that range a scheduled booking is effectively unrecorded
     * (RN-21), so the query applies the effective state. Newest lesson first (DI-95).
     */
    fun findUnrecordedBookings(fromDate: LocalDate, lastClosedDate: LocalDate): List<UnrecordedBookingRow>
}
