package ar.melocoton.bookings.application.port

import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.ExistingBooking
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.bookings.domain.MakeupRecord
import java.time.LocalDate
import java.time.YearMonth

/** Output port for bookings. */
interface BookingRepository {

    /**
     * Occupied capacity (RN-02) of each lesson of the slot on or after [fromDate], by lesson date.
     * Dates with no occupying booking are absent from the map.
     */
    fun occupancyByLessonDate(slotId: Long, fromDate: LocalDate): Map<LocalDate, Int>

    /** [occupancyByLessonDate] of each slot in one query. Slots with no occupying booking are absent from the map. */
    fun occupancyByLessonDate(slotIds: Collection<Long>, fromDate: LocalDate): Map<Long, Map<LocalDate, Int>>

    /**
     * Occupied capacity (RN-02) of every lesson of the given slots between [fromDate] and [toDate] inclusive,
     * in one query. Lessons with no occupying booking are absent from the map.
     */
    fun occupancyInRange(slotIds: Collection<Long>, fromDate: LocalDate, toDate: LocalDate): Map<LessonKey, Int>

    /** Occupied capacity (RN-02) of one lesson. Read it holding the slot lock (D-43). */
    fun occupancyOn(slotId: Long, lessonDate: LocalDate): Int

    /** True when the slot has any booking, in any state and of any date. */
    fun existsForSlot(slotId: Long): Boolean

    /** Of the given slots, the ids of those with any booking, in any state and of any date, in one query (DI-63). */
    fun slotIdsWithBookings(slotIds: Collection<Long>): Set<Long>

    /** The student's bookings in the slot, in any state, with lesson dates from [fromDate] to [toDate] inclusive. */
    fun existingStudentBookings(studentId: Long, slotId: Long, fromDate: LocalDate, toDate: LocalDate): List<ExistingBooking>

    /**
     * Stores a scheduled drop-in booking (RF-09) and writes it right away.
     * @throws ar.melocoton.bookings.domain.AlreadyBooked the student already has an active booking in the lesson (DI-41)
     */
    fun createDropIn(studentId: Long, slotId: Long, lessonDate: LocalDate): Booking

    /**
     * Stores a scheduled make-up booking of [originalBookingId] (RF-18) and writes it right away.
     * @throws ar.melocoton.bookings.domain.AlreadyBooked the student already has an active booking in the lesson (DI-41)
     */
    fun createMakeup(studentId: Long, slotId: Long, lessonDate: LocalDate, originalBookingId: Long): Booking

    /** Every make-up booking of the student, in any state, with the date of the absence it makes up (RN-01). */
    fun findMakeupRecords(studentId: Long): List<MakeupRecord>

    /** The student's fixed bookings cancelled by a workshop closure: the exceptional originals (RF-63, D-36). */
    fun findExceptionalOriginals(studentId: Long): List<Booking>

    /** The student's fixed bookings stored as Ausente recuperable (RN-13). */
    fun findRecoverableAbsences(studentId: Long): List<Booking>

    /**
     * Students with a fixed booking stored as Ausente recuperable and a lesson date before [before]. Plain read, to
     * know whom to lock. The filter is coarse: the domain decides which absences expired (RN-14).
     */
    fun findStudentIdsWithRecoverableAbsences(before: LocalDate): Set<Long>

    /** The same set as [findRecoverableAbsences], locked for update, ordered by id. */
    fun lockRecoverableAbsences(studentId: Long): List<Booking>

    /** The student's fixed bookings stored as Ausente a recuperar or No recuperable (DI-147). */
    fun findFixedAbsences(studentId: Long): List<Booking>

    /** Dates in [fromDate]..[toDate] inclusive where the student has a scheduled or present booking (RN-18). */
    fun activeLessonDates(studentId: Long, fromDate: LocalDate, toDate: LocalDate): Set<LocalDate>

    /**
     * Every fixed absence of the student in [month] stored as Ausente recuperable becomes No recuperable,
     * because that month's make-up was consumed (RN-01). Idempotent. Returns how many changed.
     */
    fun markNotRecoverableInMonth(studentId: Long, month: YearMonth): Int

    /**
     * A student with a make-up left unrecorded consumed the entitlement of the month of its absence (D-37):
     * every fixed absence stored as Ausente recuperable in that month becomes No recuperable (RN-01).
     * A make-up of an exceptional original (D-36) is ignored: it has no month's entitlement.
     * Idempotent. Returns how many changed.
     */
    fun settleUnrecordedMakeups(): Int

    /**
     * Stores a scheduled fixed booking for each date the student does not already have an active one in
     * (DI-41: a concurrent insert of the same date is skipped, not an error). Returns how many were created.
     */
    fun insertFixedIfAbsent(studentId: Long, slotId: Long, lessonDates: Collection<LocalDate>): Int

    /**
     * Cancels with [reason] the student's scheduled fixed bookings in the slot for lessons on or after
     * [fromDate]. Returns how many were cancelled.
     */
    fun cancelScheduledFixed(studentId: Long, slotId: Long, fromDate: LocalDate, reason: CancellationReason): Int

    /**
     * Every scheduled booking with lesson date on or before [lastClosedDate] becomes UNRECORDED (RF-59).
     * Idempotent. Returns how many changed.
     */
    fun markUnrecorded(lastClosedDate: LocalDate): Int

    /**
     * Slots where the student has scheduled bookings with lesson date on or after [fromDate]. Plain read, to know
     * which slots to lock before [lockScheduledByStudent]. The date filter is coarse: a lesson already started today is
     * still included, and the domain decides what is left (RF-22).
     */
    fun findScheduledSlotIds(studentId: Long, fromDate: LocalDate): Set<Long>

    /** The student's scheduled bookings of the given [types] on or after [fromDate], locked for update, by id (RF-22). */
    fun lockScheduledByStudent(studentId: Long, fromDate: LocalDate, types: Set<BookingType>): List<Booking>

    /** Students with a scheduled booking in the slot on or after [fromDate]. Plain read, to know which students to lock first (RF-06). */
    fun findScheduledStudentIds(slotId: Long, fromDate: LocalDate): Set<Long>

    /** The slot's scheduled bookings of the given [types] on or after [fromDate], locked for update, by id (RF-06). */
    fun lockScheduledBySlot(slotId: Long, fromDate: LocalDate, types: Set<BookingType>): List<Booking>

    /** Students with a scheduled booking in the lesson. Plain read, to know which students to lock first (RF-51). */
    fun findScheduledStudentIdsOn(slotId: Long, lessonDate: LocalDate): Set<Long>

    /** The lesson's scheduled bookings of every type, locked for update, by id (RF-51). */
    fun lockScheduledByLesson(slotId: Long, lessonDate: LocalDate): List<Booking>

    /** Writes the state of bookings already loaded in this transaction. */
    fun saveAll(bookings: Collection<Booking>)

    /** The slot of a booking, or null when it does not exist. Plain read, to know which slot to lock. */
    fun findSlotId(bookingId: Long): Long?

    /**
     * The booking, without locking it. A plain read, to know which student and slot to lock. It returns a detached
     * snapshot that must never be saved, and it leaves nothing in the persistence context, so a later [lockById]
     * in the same transaction reads the row afresh.
     */
    fun findById(bookingId: Long): Booking?

    /** The booking, locked for update. */
    fun lockById(bookingId: Long): Booking?

    /** Writes the state of a booking already loaded in this transaction. */
    fun save(booking: Booking)
}
