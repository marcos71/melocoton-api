package ar.melocoton.bookings.domain

import ar.melocoton.shared.domain.BusinessRuleViolation
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** A student's place in one lesson (a slot on a date), as the use cases that change it need it. */
class Booking(
    val id: Long,
    val studentId: Long,
    val slotId: Long,
    val lessonDate: LocalDate,
    val type: BookingType,
    status: BookingStatus,
    cancellationReason: CancellationReason?,
    attendanceRecordedBy: Long? = null,
    attendanceRecordedAt: Instant? = null,
    /** For a make-up, the absent booking it makes up. */
    val originalBookingId: Long? = null,
    lateCancellation: Boolean = false,
) {
    var status: BookingStatus = status
        private set

    var cancellationReason: CancellationReason? = cancellationReason
        private set

    /** Who recorded the attendance and when; both null while no attendance is recorded (V1 pair check). */
    var attendanceRecordedBy: Long? = attendanceRecordedBy
        private set

    var attendanceRecordedAt: Instant? = attendanceRecordedAt
        private set

    /**
     * A teacher marks or corrects the attendance (CU-18, RF-49). See [attendanceViolation] for the rules that
     * apply. Sending the same mark again changes nothing and keeps the first recorder.
     *
     * Correcting a drop-in from Ausente to Presente takes a place again (RN-02), so it needs one; a fixed
     * booking may exceed the capacity (DI-43, DI-98).
     *
     * @param slotStartTime start time of the booking's slot
     * @param occupancy occupied places of the lesson, read holding the slot lock (D-43)
     * @param now in the workshop's time zone
     * @param recordedAt the same moment, to store in UTC
     * @return true when the booking changed and has to be saved
     * @throws BusinessRuleViolation the window is closed, the status or type does not allow it, or the lesson is full
     */
    fun recordAttendance(
        mark: AttendanceMark,
        slotStartTime: LocalTime,
        occupancy: Int,
        capacity: Int,
        recordedBy: Long,
        now: LocalDateTime,
        recordedAt: Instant,
    ): Boolean {
        attendanceViolation(type, status, lessonDate, slotStartTime, mark, now)?.let { throw it }
        val target = attendanceResult(type, mark)
        if (target == status) return false
        if (!status.occupiesCapacity && target.occupiesCapacity) requirePlaceUnlessFixed(capacity, occupancy)
        status = target
        attendanceRecordedBy = recordedBy
        attendanceRecordedAt = recordedAt
        return true
    }

    /**
     * A teacher records the attendance of an unrecorded booking afterwards (DI-106). One mark, final: there is
     * no correction, because the same-day window is already closed. See [lateAttendanceViolation].
     *
     * @param now in the workshop's time zone
     * @param recordedAt the same moment, to store in UTC
     * @throws BusinessRuleViolation the lesson is too old, the booking is not unrecorded, or it is a make-up
     */
    fun recordLateAttendance(mark: AttendanceMark, recordedBy: Long, now: LocalDateTime, recordedAt: Instant) {
        lateAttendanceViolation(type, status, lessonDate, now)?.let { throw it }
        status = attendanceResult(type, mark)
        attendanceRecordedBy = recordedBy
        attendanceRecordedAt = recordedAt
    }

    /** True when a make-up was cancelled less than 24 hours before the lesson (RN-08). */
    var lateCancellation: Boolean = lateCancellation
        private set

    private fun requirePlaceUnlessFixed(capacity: Int, occupancy: Int) {
        if (type != BookingType.FIXED) requireFreePlace(capacity, occupancy)
    }

    /**
     * The lead teacher cancels a student's drop-in class (RF-52, DI-44). Only a scheduled booking
     * can be cancelled, and only before the lesson starts; it frees the place (RN-02).
     *
     * @param slotStartTime start time of the booking's slot
     * @param now in the workshop's time zone
     * @throws BookingNotFound the booking belongs to another student or is not a drop-in
     * @throws BookingStatusConflict the booking is not scheduled
     * @throws LessonAlreadyStarted the lesson has started
     */
    fun cancelDropIn(studentId: Long, slotStartTime: LocalTime, now: LocalDateTime) {
        if (this.studentId != studentId || type != BookingType.DROP_IN) throw BookingNotFound()
        if (status != BookingStatus.SCHEDULED) throw BookingStatusConflict()
        if (lessonHasStarted(lessonDate, slotStartTime, now)) throw LessonAlreadyStarted()
        status = BookingStatus.CANCELLED
        cancellationReason = CancellationReason.TEACHER
    }

    /** @throws BookingNotFound the booking belongs to another student */
    fun requireOwnedBy(studentId: Long) {
        if (this.studentId != studentId) throw BookingNotFound()
    }

    /**
     * The student cancels a scheduled make-up (RF-18, RN-08). Cancelling less than 24 hours before the lesson
     * needs the student's confirmation, and then the month's make-up is not returned.
     *
     * @param slotStartTime start time of the booking's slot
     * @param now in the workshop's time zone
     * @return true when the month's entitlement is restored
     * @throws BookingStatusConflict the booking is not a scheduled make-up
     * @throws LessonAlreadyStarted the lesson has started
     * @throws LateCancellationNotConfirmed it is a late cancellation and [acceptLateCancellation] is false
     */
    fun cancelMakeup(
        reason: CancellationReason,
        slotStartTime: LocalTime,
        acceptLateCancellation: Boolean,
        now: LocalDateTime,
    ): Boolean {
        if (type != BookingType.MAKEUP || status != BookingStatus.SCHEDULED) {
            throw BookingStatusConflict("Solo se puede cancelar una recuperación programada.")
        }
        if (lessonHasStarted(lessonDate, slotStartTime, now)) throw LessonAlreadyStarted()
        val late = isLateCancellation(lessonDate, slotStartTime, now)
        if (late && !acceptLateCancellation) throw LateCancellationNotConfirmed()
        status = BookingStatus.CANCELLED
        cancellationReason = reason
        lateCancellation = late
        return !late
    }

    /**
     * Cancels a scheduled booking on the workshop's side: a withdrawal, an enrollment change, a deactivated
     * slot or a closure (RF-06, RF-21, RF-22). It always returns the entitlement, so it is never a late
     * cancellation (RN-08). A started lesson or a booking that is not scheduled stays as it is.
     *
     * @param slotStartTime start time of the booking's slot
     * @param now in the workshop's time zone
     * @return true when the booking was cancelled and has to be saved
     */
    fun cancelFor(reason: CancellationReason, slotStartTime: LocalTime, now: LocalDateTime): Boolean {
        require(reason in WORKSHOP_SIDE_REASONS) { "$reason is not a reason the workshop cancels for" }
        if (status != BookingStatus.SCHEDULED || lessonHasStarted(lessonDate, slotStartTime, now)) return false
        status = BookingStatus.CANCELLED
        cancellationReason = reason
        lateCancellation = false
        return true
    }

    /**
     * Persists the effective status of an absence (RN-14, RN-21, D-39): the same value [effectiveAbsenceStatus] shows
     * when reading, which may also come from the consumption of the month's entitlement (D-37).
     *
     * @param makeups every make-up booking of the student
     * @param hasOpenRequest the student has an open request for this absence
     * @return true when the status changed and the booking has to be saved
     */
    fun settleAbsence(
        makeups: Collection<MakeupRecord>,
        hasOpenRequest: Boolean,
        absenceMaxAgeMonths: Int,
        now: LocalDateTime,
    ): Boolean {
        val effective = effectiveAbsenceStatus(id, status, lessonDate, makeups, hasOpenRequest, absenceMaxAgeMonths, now)
        if (effective == status) return false
        status = effective
        return true
    }

    /**
     * Called on the original once its make-up has a result (RN-10, D-37, DI-106). A late Presente reverts a Not
     * recoverable absence to Made up.
     *
     * An exceptional original (D-36, DI-215) never uses a month's entitlement: Presente turns its Cancelled
     * status into Made up (TT:40); any other result leaves it Cancelled, so the exceptional right is consumed
     * without touching the original.
     *
     * @return true when the make-up consumed the entitlement of the original's month
     */
    fun applyMakeupResult(makeup: Booking): Boolean {
        require(makeup.originalBookingId == id) { "Booking ${makeup.id} is not a make-up of booking $id" }
        if (isExceptionalOriginal) {
            if (makeup.status == BookingStatus.PRESENT && status == BookingStatus.CANCELLED) status = BookingStatus.MADE_UP
            return false
        }
        val resolved = when (makeup.status) {
            BookingStatus.PRESENT -> BookingStatus.MADE_UP
            BookingStatus.ABSENT, BookingStatus.UNRECORDED -> BookingStatus.NOT_RECOVERABLE
            BookingStatus.CANCELLED -> if (makeup.lateCancellation) BookingStatus.NOT_RECOVERABLE else null
            else -> null
        } ?: return false
        if (status in RESOLVABLE_ABSENCES) status = resolved
        return true
    }
}

private val WORKSHOP_SIDE_REASONS = setOf(
    CancellationReason.WITHDRAWAL,
    CancellationReason.ENROLLMENT_CHANGE,
    CancellationReason.SLOT_DEACTIVATED,
    CancellationReason.WORKSHOP_CLOSURE,
)

private val RESOLVABLE_ABSENCES = setOf(BookingStatus.ABSENT_RECOVERABLE, BookingStatus.NOT_RECOVERABLE)

/** What a student already has booked in a lesson, to decide which fixed bookings are missing. */
data class ExistingBooking(
    val lessonDate: LocalDate,
    val status: BookingStatus,
    val cancellationReason: CancellationReason?,
)
