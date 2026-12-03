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

    /** The request that created the make-up booking, locked for update. */
    fun lockByMakeupBookingId(bookingId: Long): MakeupRequest?

    /** Writes the state of a request already loaded in this transaction. */
    fun save(request: MakeupRequest)
}
