package ar.melocoton.bookings.domain

/** Whether a drop-in class has already been paid, shown to both teachers (RN-11, D-29). */
enum class PrepaymentStatus { PREPAID, NOT_PREPAID }

/** RN-11: only a drop-in class is paid per class; any other booking has no prepayment status. */
fun prepaymentStatusOf(type: BookingType, prepaid: Boolean): PrepaymentStatus? = when {
    type != BookingType.DROP_IN -> null
    prepaid -> PrepaymentStatus.PREPAID
    else -> PrepaymentStatus.NOT_PREPAID
}
