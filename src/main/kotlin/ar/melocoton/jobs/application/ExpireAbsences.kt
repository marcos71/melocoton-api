package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDateTime

/**
 * Persists the expiry of the recoverable absences (RN-14, RN-21, RF-60, D-39): an Ausente recuperable whose request
 * window passed, with no open request or scheduled make-up protecting it, becomes No recuperable. The domain decides
 * ([ar.melocoton.bookings.domain.Booking.settleAbsence]), so what is stored equals what the reads already show.
 *
 * Idempotent. Not `@Transactional`: each student is its own transaction, so a failure (a lock timeout, say) does not
 * undo the others; the run goes on and fails at the end, and the next run retries it. Lock order inside each one:
 * the student, then their absences, in ascending id. It only reads the make-up request; a stale read only keeps an
 * absence recoverable until the next run.
 */
@Service
class ExpireAbsences(
    private val students: StudentRepository,
    private val bookings: BookingRepository,
    private val requests: MakeupRequestRepository,
    private val settings: SettingsRepository,
    private val transactions: TransactionRunner,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    /** @throws Exception the first failure, with the later ones suppressed, after every student was tried */
    fun expire(): JobResult {
        val ranAt = clock.instant()
        val now = LocalDateTime.ofInstant(ranAt, WorkshopTime.ZONE)
        val maxAge = settings.get().absenceMaxAgeMonths
        val studentIds = bookings.findStudentIdsWithRecoverableAbsences(now.toLocalDate()).sorted()
        val affected = transactions.forEachStudent("expire-absences", studentIds, log) { settleStudent(it, maxAge, now) }
        return JobResult(affected, ranAt)
    }

    private fun settleStudent(studentId: Long, maxAge: Int, now: LocalDateTime): Int {
        students.lockById(studentId) ?: return 0
        val absences = bookings.lockRecoverableAbsences(studentId)
        val makeups = bookings.findMakeupRecords(studentId)
        val openRequest = requests.findOpenByStudent(studentId)?.takeIf { it.isOpen(now) }
        val changed = absences.filter { it.settleAbsence(makeups, openRequest?.originalBookingId == it.id, maxAge, now) }
        bookings.saveAll(changed)
        return changed.size
    }
}
