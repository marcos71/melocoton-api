package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.lastClosedLessonDate
import ar.melocoton.shared.domain.WorkshopTime
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime

/** What a job run did: how many rows it changed and the instant it ran. */
data class JobResult(val affected: Int, val ranAt: Instant)

/**
 * The 23:59 close (CU-18 P1, RF-59, RN-21, D-35, D-44): every scheduled booking whose attendance window has
 * closed becomes unrecorded. It covers previous days left pending too, which the catalog requires, so a
 * missed run is made up by the next one.
 *
 * In the same transaction, a make-up left unrecorded consumes its month's entitlement and the student's
 * recoverable absences of that month are lost (D-37). `affected` counts both kinds of change.
 *
 * It is idempotent, so the 15-minute timer of iteration 7 may call it as well.
 */
@Service
class CloseAttendance(
    private val bookings: BookingRepository,
    private val clock: Clock,
) {

    @Transactional
    fun close(): JobResult {
        val ranAt = clock.instant()
        val now = LocalDateTime.ofInstant(ranAt, WorkshopTime.ZONE)
        val unrecorded = bookings.markUnrecorded(lastClosedLessonDate(now))
        val settled = bookings.settleUnrecordedMakeups()
        return JobResult(unrecorded + settled, ranAt)
    }
}
