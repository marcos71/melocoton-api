package ar.melocoton.bookings.application.port

import java.time.LocalDate

/** Output port for the reads that compose the Hoy screen (DI-21, DI-60). */
interface TodayQueries {

    /**
     * Every booking of the slots on [lessonDate] that is not cancelled, ordered by student name and then
     * id, an order that does not change once attendance is recorded (DI-92). The status is the stored one.
     */
    fun findBookings(slotIds: Collection<Long>, lessonDate: LocalDate): List<TodayBookingRow>

    /** The pieces of the students that are neither voided nor finished (DI-100), ordered by id. */
    fun findActivePieces(studentIds: Collection<Long>): List<TodayPieceRow>
}
