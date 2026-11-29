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
     * Returns the booking to scheduled, as if it had never been marked (DI-99). Same window and blocks as a
     * correction, but no start-time check. Undoing a scheduled booking changes nothing.
     *
     * Undoing an Ausente takes the place back, so it follows the rule of [recordAttendance] (DI-98).
     *
     * @param occupancy occupied places of the lesson, read holding the slot lock (D-43)
     * @return true when the booking changed and has to be saved
     * @throws BusinessRuleViolation the window is closed, the status or type does not allow it, or the lesson is full
     */
    fun undoAttendance(occupancy: Int, capacity: Int, now: LocalDateTime): Boolean {
        attendanceUndoViolation(type, status, lessonDate, now)?.let { throw it }
        if (status == BookingStatus.SCHEDULED) return false
        if (!status.occupiesCapacity) requirePlaceUnlessFixed(capacity, occupancy)
        status = BookingStatus.SCHEDULED
        attendanceRecordedBy = null
        attendanceRecordedAt = null
        return true
    }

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
}

/** What a student already has booked in a lesson, to decide which fixed bookings are missing. */
data class ExistingBooking(
    val lessonDate: LocalDate,
    val status: BookingStatus,
    val cancellationReason: CancellationReason?,
)
