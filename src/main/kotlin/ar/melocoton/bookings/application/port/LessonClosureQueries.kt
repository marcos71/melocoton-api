package ar.melocoton.bookings.application.port

import java.time.Instant
import java.time.LocalDate

/** A drop-in student of the lesson, with the phone the teacher needs to warn them (CU-19 4c). */
data class ClosureDropIn(val studentId: Long, val name: String, val phone: String)

/** What closing a lesson reaches, as stored (CU-19 2, DI-180). */
data class LessonClosureImpactRows(
    val fixedBookings: Int,
    val makeupBookings: Int,
    val openRequests: Int,
    val dropIns: List<ClosureDropIn>,
)

/** Output port for the lesson closure preview: a read composed from bookings, requests and students (DI-60). */
interface LessonClosureQueries {

    /**
     * The scheduled fixed and make-up bookings of the lesson (counted), the open requests that would book it (counted:
     * pending with that target, or counter-proposed with that proposal and not yet expired at [at], by effective
     * state, RN-21), and the students with a scheduled drop-in in it, ordered by name.
     */
    fun findImpact(slotId: Long, lessonDate: LocalDate, at: Instant): LessonClosureImpactRows

    /** The students with a scheduled drop-in in the lesson, ordered by name. */
    fun findDropIns(slotId: Long, lessonDate: LocalDate): List<ClosureDropIn>
}
