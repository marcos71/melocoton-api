package ar.melocoton.payments.domain

/** The drop-in classes the payment form offers: none for an inactive payer (DI-112), never a cancelled one (DI-118). */
fun <T> payableDropInBookingsOf(active: Boolean, bookings: List<T>, cancelled: (T) -> Boolean): List<T> =
    if (active) bookings.filterNot(cancelled) else emptyList()

/** The drop-in classes a student's payments list: none for a monthly student (DI-121), never a cancelled one (DI-118). */
fun <T> listedDropInBookingsOf(monthly: Boolean, bookings: List<T>, cancelled: (T) -> Boolean): List<T> =
    if (monthly) emptyList() else bookings.filterNot(cancelled)
