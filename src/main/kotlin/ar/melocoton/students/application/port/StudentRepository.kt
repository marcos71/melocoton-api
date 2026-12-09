package ar.melocoton.students.application.port

import ar.melocoton.students.domain.Student
import java.time.LocalDate

/**
 * Output port for the write side of students: creating the student part of an account and the fixed
 * slot, which the bookings use cases also use. The screen reads are in [StudentQueries] (DI-60).
 */
interface StudentRepository {

    /** Stores the student part of an account that already exists, and writes it right away. */
    fun create(student: Student)

    /** True when the id is a student's, in any state; false when it does not exist or is another role's. */
    fun exists(id: Long): Boolean

    /** Same as [lockById] without the lock, for plain reads. */
    fun findById(id: Long): Student?

    /**
     * The student part of an account, with the account state, locked for update. It is the first lock of
     * every booking use case, taken before any slot (lock order: student, then slots by ascending id).
     * Null when the id is not a student's.
     */
    fun lockById(id: Long): Student?

    /** Writes the fixed slot of a student already locked in this transaction. */
    fun saveFixedSlot(student: Student)

    /**
     * Writes the whole state of a student already locked in this transaction: the enrollment type, the fixed slot
     * the monthly start date and the scheduled withdrawal date of `student`, and the account state of `app_user`, which is the only
     * source of whether the student is active.
     */
    fun save(student: Student)

    /** Ids of the students whose fixed slot is [slotId], active or not, ascending. Plain read: lock each student before acting on it. */
    fun findIdsByFixedSlot(slotId: Long): List<Long>

    /**
     * Active students whose fixed slot is [slotId], not counting [excluding] (DI-66). Read it holding the
     * slot lock, after taking it: that is what makes the capacity limit safe under concurrency (D-43).
     */
    fun countFixedStudents(slotId: Long, excluding: Long? = null): Int

    /** [countFixedStudents] of each slot in one query. Slots without fixed students are absent from the map. */
    fun countFixedStudentsBySlot(slotIds: Collection<Long>): Map<Long, Int>

    /** Ids of the active monthly students whose fixed slot is active, ascending. Plain read: lock each student before acting on it. */
    fun findIdsWithActiveFixedSlot(): List<Long>

    /** Ids of active students whose scheduled withdrawal is due on or before [today], ascending. Plain read: lock each one. */
    fun findIdsWithWithdrawalDue(today: LocalDate): List<Long>
}
