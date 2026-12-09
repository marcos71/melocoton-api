package ar.melocoton.students.application.port

/** Output port for the screen reads of withdrawal requests (DI-60). */
interface WithdrawalRequestQueries {

    /** Pending requests, oldest first by creation and then id (DI-96). */
    fun findPending(): List<WithdrawalRequestRow>

    /** The student's requests in any state, newest first. */
    fun findByStudent(studentId: Long): List<WithdrawalRequestRow>

    /** The request with its student's name and phone. Null when it does not exist. */
    fun findDetail(requestId: Long): WithdrawalRequestDetail?
}
