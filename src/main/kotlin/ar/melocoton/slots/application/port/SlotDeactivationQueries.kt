package ar.melocoton.slots.application.port

import java.time.LocalDate

/** A student a deactivation reaches, with the phone the teacher needs to warn them (RN-17 4c). */
data class AffectedStudent(val id: Long, val name: String, val phone: String)

/** A student and the lesson date a deactivation takes away from them. */
data class AffectedLesson(val student: AffectedStudent, val lessonDate: LocalDate)

/**
 * A fixed student of the slot, with the 1st of the month their scheduled withdrawal takes effect, if any (DI-187): the deactivation applies it at once (DI-191);
 * and whether they have a pending withdrawal request, which the deactivation closes (DI-190, DI-194).
 */
data class AffectedFixedStudent(val student: AffectedStudent, val withdrawalEffectiveDate: LocalDate?, val pendingWithdrawalRequest: Boolean)

/** Everything a slot deactivation reaches, as stored (RF-06, DI-180). */
data class SlotDeactivationRows(
    val fixedStudents: List<AffectedFixedStudent>,
    val fixedBookingCount: Int,
    val makeupBookings: List<AffectedLesson>,
    val dropInBookings: List<AffectedLesson>,
    val openRequests: List<AffectedLesson>,
) {
    /** Whether the deactivation still has something to release: fixed students, future bookings or open requests. */
    val hasLeftovers: Boolean
        get() = fixedStudents.isNotEmpty() || fixedBookingCount > 0 || makeupBookings.isNotEmpty() ||
            dropInBookings.isNotEmpty() || openRequests.isNotEmpty()
}

/** Output port for the slot deactivation screen: a read composed from students, bookings and requests (DI-60). */
interface SlotDeactivationQueries {

    /**
     * The fixed students of the slot with their scheduled withdrawal date and whether they have a pending withdrawal request, its scheduled bookings with lesson date on or after [fromDate] by type, and the
     * stored open requests that would book a lesson of it. Names and phones come with them.
     */
    fun findImpact(slotId: Long, fromDate: LocalDate): SlotDeactivationRows
}
