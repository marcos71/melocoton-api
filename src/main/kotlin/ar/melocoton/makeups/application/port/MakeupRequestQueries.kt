package ar.melocoton.makeups.application.port

import ar.melocoton.bookings.domain.MakeupCandidateKind
import ar.melocoton.makeups.domain.MakeupRequest
import java.time.LocalDate
import java.time.LocalTime

/** A request with what the screens show next to it. */
data class MakeupRequestRow(
    val request: MakeupRequest,
    val studentName: String,
    val originalLessonDate: LocalDate,
    val originalStartTime: LocalTime,
    val targetEndTime: LocalTime,
    /** Null unless the request was counter-proposed. */
    val proposedEndTime: LocalTime?,
    /** EXCEPTIONAL when the original is a lesson closed by the workshop (RF-63). */
    val originalKind: MakeupCandidateKind,
)

/** Output port for the make-up screens: reads composed from several tables, as read models. */
interface MakeupRequestQueries {

    /** Requests stored as pending, the soonest target lesson first, then by id (DI-140). */
    fun findPending(): List<MakeupRequestRow>

    /** The student's requests in any state, newest first (DI-148). */
    fun findByStudent(studentId: Long): List<MakeupRequestRow>

    /** The student's request stored as PENDING or COUNTER_PROPOSED, if any; it may already be due. */
    fun findOpenByStudent(studentId: Long): MakeupRequestRow?

    /** One request, or null when it does not exist. */
    fun findDetail(requestId: Long): MakeupRequestRow?
}
