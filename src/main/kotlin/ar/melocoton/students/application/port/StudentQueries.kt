package ar.melocoton.students.application.port

import ar.melocoton.auth.domain.EmailOwner
import ar.melocoton.pieces.domain.PieceStatus
import ar.melocoton.students.domain.StudentFilter
import ar.melocoton.students.domain.StudentStatusFilter
import java.time.LocalDate

/**
 * Output port for the composed reads of the students screens (PLAN :175, DI-21, DI-60): they join the
 * account, the student, the fixed slot and the bookings in the adapter, so this module does not use the
 * other modules' persistence.
 */
interface StudentQueries {

    /** The profile, or null when the id is not a student's (it does not exist, or it is another role's). */
    fun findProfile(id: Long): StudentProfile?

    /** Students matching [filter], ordered by name ignoring case and then id. */
    fun findAll(filter: StudentFilter): List<StudentSummary>

    /** Students in the given state with only name and phone, ordered by name ignoring case and then id (DI-76). */
    fun findDirectory(status: StudentStatusFilter): List<StudentDirectoryEntry>

    /**
     * Scheduled bookings of the student for lessons on or after [fromDate], with their slot's day and time.
     * The adapter returns them ordered by lesson date, start time and id.
     * The date filter is coarse: whether today's lesson has started is for the domain to decide.
     */
    fun findUpcomingLessons(id: Long, fromDate: LocalDate): List<UpcomingLesson>

    /** Same as [findUpcomingLessons] without [limit], but returns only the first [limit] lessons. */
    fun findUpcomingLessons(id: Long, fromDate: LocalDate, limit: Int): List<UpcomingLesson>

    /** The student's pieces that are not Finished and not voided, oldest first (CU-11 2a, RN-20). */
    fun findUnfinishedPieces(studentId: Long): List<UnfinishedPiece>

    /**
     * How many non-voided pieces (RN-20) the student has in each status, Finished included. A status with no pieces
     * is absent from the map.
     */
    fun countPiecesByStatus(studentId: Long): Map<PieceStatus, Int>

    /** The student account with this email, ignoring case. Null when none (DI-59). */
    fun findOwnerByEmail(email: String): EmailOwner?
}
