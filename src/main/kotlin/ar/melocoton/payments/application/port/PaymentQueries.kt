package ar.melocoton.payments.application.port

/** Output port for the payment screens: reads composed from several tables, as read models (DI-60). */
interface PaymentQueries {

    /** The student as a payer, in any state. Null when the id is not a student's. */
    fun findPayer(studentId: Long): Payer?

    /**
     * The monthly students as payers, ordered by lower(name), id. With [studentIds] null, every active
     * monthly student; with ids, those of them that are monthly, active or not. Reads the paid months in one query.
     */
    fun findMonthlyPayers(studentIds: Collection<Long>?): List<Payer>

    /**
     * The active students of any enrollment type as payers, ordered by lower(name), id; with [studentIds], only those
     * of them (DI-174). Reads the paid months and the closed spans in one query each.
     */
    fun findActivePayers(studentIds: Collection<Long>?): List<Payer>

    /** Every drop-in booking of the student, cancelled ones included, by lesson date ascending. */
    fun findDropInBookings(studentId: Long): List<DropInBookingPayment>

    /** The drop-in booking [bookingId] of the student, cancelled or not. Null when it does not exist, is another student's or is not a drop-in (DI-118). */
    fun findDropInBooking(bookingId: Long, studentId: Long): DropInBookingPayment?

    /** Payments matching the filter, paidOn desc then id desc, strictly after [after] and at most [limit] (DI-115). */
    fun findPage(filter: PaymentFilter, after: PaymentCursor?, limit: Int): PaymentPage

    /** Every payment of the student, paidOn desc then id desc. */
    fun findByStudent(studentId: Long): List<PaymentListItem>
}
