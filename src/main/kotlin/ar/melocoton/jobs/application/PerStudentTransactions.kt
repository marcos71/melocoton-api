package ar.melocoton.jobs.application

import ar.melocoton.shared.application.port.TransactionRunner
import org.slf4j.Logger

/**
 * Runs [work] for each student in its own transaction, in the given order. A failure does not undo or stop the
 * others; it is logged and, after every student was tried, the first one is thrown with the rest suppressed.
 * The two log lines are the RNF-18 trace of a partial run.
 *
 * It only isolates the students when no transaction is open in the caller: with one, they would all join it.
 *
 * @return the sum of what [work] returned for the students that committed
 */
internal fun TransactionRunner.forEachStudent(job: String, studentIds: Iterable<Long>, log: Logger, work: (Long) -> Int): Int {
    var affected = 0
    val failures = mutableListOf<Exception>()
    studentIds.forEach { studentId ->
        try {
            affected += inTransaction { work(studentId) }
        } catch (e: Exception) {
            log.warn("job={} student {} failed; the next run retries it", job, studentId, e)
            failures += e
        }
    }
    if (failures.isNotEmpty()) {
        log.warn("job={} affected={} failed={}", job, affected, failures.size)
        throw failures.first().also { first -> failures.drop(1).forEach(first::addSuppressed) }
    }
    return affected
}
