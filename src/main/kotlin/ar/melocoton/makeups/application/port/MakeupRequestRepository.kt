package ar.melocoton.makeups.application.port

import ar.melocoton.makeups.domain.MakeupRequest
import java.time.Instant
import java.time.LocalDate

/** Output port for make-up requests. */
interface MakeupRequestRepository {

    /**
     * Stores a pending request and writes it right away.
     * @throws ar.melocoton.makeups.domain.OpenRequestExists the student already has an open request (RN-07)
     */
    fun create(
        studentId: Long,
        originalBookingId: Long,
        targetSlotId: Long,
        targetDate: LocalDate,
        createdBy: Long,
        createdAt: Instant,
    ): MakeupRequest

    /** The request, without locking it. */
    fun findById(requestId: Long): MakeupRequest?

    /** The request, locked for update. */
    fun lockById(requestId: Long): MakeupRequest?

    /** The student's pending or counter-proposed request as stored, locked for update. */
    fun lockOpenByStudent(studentId: Long): MakeupRequest?

    /** The student's pending or counter-proposed request as stored, without locking it. Plain read, to know whom to lock. */
    fun findOpenByStudent(studentId: Long): MakeupRequest?

    /**
     * Students with a PENDING request whose target lesson is on or before [today]: a coarse pre-filter, wider than
     * the rule; the domain decides under the lock (MakeupRequest.expireIfDue). Plain read, to know whom to lock.
     */
    fun findStudentIdsWithPendingRequestUpTo(today: LocalDate): Set<Long>

    /** Students with a COUNTER_PROPOSED request whose expiry is at or before [at]. Plain read, to know whom to lock. */
    fun findStudentIdsWithCounterProposalExpiredBy(at: Instant): Set<Long>

    /**
     * Students whose request, as stored, is open and would book a lesson of [slotId]: pending with that target,
     * or counter-proposed with that proposal (RF-06). Plain read, to know which students to lock first.
     */
    fun findOpenStudentIdsTargeting(slotId: Long): Set<Long>

    /**
     * Students whose request, as stored, is open and would book exactly the lesson [lessonDate] of [slotId]: pending
     * with that target, or counter-proposed with that proposal (RF-51). Plain read, to know which students to lock first.
     */
    fun findOpenStudentIdsTargetingLesson(slotId: Long, lessonDate: LocalDate): Set<Long>

    /** The request that created the make-up booking, locked for update. */
    fun lockByMakeupBookingId(bookingId: Long): MakeupRequest?

    /** Writes the state of a request already loaded in this transaction. */
    fun save(request: MakeupRequest)
}
