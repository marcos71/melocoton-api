package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.StudentWithdrawalSteps
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentAuditEntry
import ar.melocoton.students.domain.StudentAuditEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime

/**
 * The daily application of the scheduled withdrawals (RN-21, D-35, D-44, DI-187): every active student whose effective
 * date has come becomes inactive without a fixed slot, and what is left of their future bookings and open make-up
 * request is cancelled (the scheduling already cancelled what was on or after the date, so this is a safety net).
 * The span it closes ends the day before the effective date, whenever the job runs.
 *
 * It is idempotent and a missed run is made up by the next one. Not `@Transactional`: each student is its own
 * transaction, so a failure does not undo the others and the next run picks it up. A failure does not stop the
 * others: the run goes on with the next student and fails at the end, so the timer runs it again. Each one is locked
 * and read again (a concurrent undo may have won), in the lock order of [ar.melocoton.students.application.WithdrawStudent].
 */
@Service
class ApplyScheduledWithdrawals(
    private val students: StudentRepository,
    slots: SlotRepository,
    bookings: BookingRepository,
    makeupRequests: MakeupRequestRepository,
    private val audit: StudentAuditRepository,
    private val transactions: TransactionRunner,
    private val clock: Clock,
) {
    private val steps = StudentWithdrawalSteps(bookings, slots, makeupRequests)
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * `affected` is the number of students withdrawn in this run.
     *
     * @throws Exception the first failure, with the later ones suppressed, after every student was tried
     */
    fun apply(): JobResult {
        val ranAt = clock.instant()
        val now = LocalDateTime.ofInstant(ranAt, WorkshopTime.ZONE)
        var affected = 0
        val failures = mutableListOf<Exception>()
        students.findIdsWithWithdrawalDue(now.toLocalDate()).forEach { studentId ->
            try {
                affected += transactions.inTransaction { applyTo(studentId, now, ranAt) }
            } catch (e: Exception) {
                log.warn("Scheduled withdrawal of student {} failed; the next run retries it", studentId, e)
                failures += e
            }
        }
        if (failures.isNotEmpty()) {
            log.warn("job=apply-scheduled-withdrawals affected={} failed={}", affected, failures.size)
            throw failures.first().also { first -> failures.drop(1).forEach(first::addSuppressed) }
        }
        return JobResult(affected, ranAt)
    }

    /** Returns 1 when the student was withdrawn, 0 when there was nothing to do any more. */
    private fun applyTo(studentId: Long, now: LocalDateTime, at: Instant): Int {
        val student = students.lockById(studentId) ?: return 0
        if (!student.isWithdrawalDue(now.toLocalDate())) return 0

        val effectiveDate = checkNotNull(student.withdrawalEffectiveDate)
        val closedSpan = student.applyScheduledWithdrawal(now.toLocalDate())
        steps.cancelFrom(studentId, effectiveDate, requestsFrom = null, now = now, at = at)
        students.save(student)
        audit.append(
            StudentAuditEntry(
                studentId = studentId, event = StudentAuditEvent.WITHDRAWAL, occurredAt = at, userId = null,
                withdrawalRequestId = null, reason = null, enrollmentType = null, closedSpan = closedSpan,
            ),
        )
        return 1
    }
}
