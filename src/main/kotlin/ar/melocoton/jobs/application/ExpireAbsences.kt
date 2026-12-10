package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/**
 * Persists the expiry of the recoverable absences (RN-14, RN-21, RF-60, D-39): an Ausente recuperable whose request
 * window passed, with no open request or scheduled make-up protecting it, becomes No recuperable. The domain decides
 * ([ar.melocoton.bookings.domain.Booking.settleAbsence]), so what is stored equals what the reads already show.
 *
 * Idempotent. Lock order: each student, then their absences, in ascending id. It only reads the make-up request;
 * a stale read only keeps an absence recoverable until the next run.
 */
@Service
class ExpireAbsences(
    private val students: StudentRepository,
    private val bookings: BookingRepository,
    private val requests: MakeupRequestRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    @Transactional
    fun expire(): JobResult {
        val ranAt = clock.instant()
        val now = LocalDateTime.ofInstant(ranAt, WorkshopTime.ZONE)
        val maxAge = settings.get().absenceMaxAgeMonths
        val affected = bookings.findStudentIdsWithRecoverableAbsences(now.toLocalDate()).sorted()
            .sumOf { settleStudent(it, maxAge, now) }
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
