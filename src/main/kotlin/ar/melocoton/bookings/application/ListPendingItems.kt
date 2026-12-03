package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.PendingItems
import ar.melocoton.bookings.application.port.PendingItemsQueries
import ar.melocoton.bookings.application.port.PendingMakeupRequest
import ar.melocoton.bookings.domain.lastClosedLessonDate
import ar.melocoton.bookings.domain.unrecordedLookbackStart
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.Role
import ar.melocoton.shared.domain.WorkshopTime
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/**
 * The Pendientes screen: the bookings whose attendance was never recorded in the last 30 days (DI-94, DI-95)
 * and, for the lead teacher only, the make-up requests that wait for her answer (DI-96, DI-154).
 * A scheduled booking whose window has closed counts without waiting for the close-attendance job (RN-21).
 */
@Service
class ListPendingItems(
    private val queries: PendingItemsQueries,
    private val makeupRequests: MakeupRequestQueries,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(role: Role): PendingItems {
        val now = WorkshopTime.now(clock)
        val unrecorded = queries.findUnrecordedBookings(
            fromDate = unrecordedLookbackStart(now.toLocalDate()),
            lastClosedDate = lastClosedLessonDate(now),
        )
        return PendingItems(unrecorded, if (role == Role.LEAD_TEACHER) pendingMakeupRequests(now) else emptyList())
    }

    /** Only the effectively pending ones, in the order of DI-140; a counter-proposal waits for the student, not the teacher. */
    private fun pendingMakeupRequests(now: LocalDateTime): List<PendingMakeupRequest> {
        val rows = makeupRequests.findPending().filter { it.request.effectiveStatus(now) == MakeupRequestStatus.PENDING }
        if (rows.isEmpty()) return emptyList()
        val dueDay = settings.get().paymentDueDay
        val standings = payments.findMonthlyPayers(rows.map { it.request.studentId })
            .mapNotNull { payer -> payer.standing(dueDay, now.toLocalDate())?.let { payer.studentId to it.standing } }
            .toMap()
        return rows.map { PendingMakeupRequest(it, standings[it.request.studentId]) }
    }
}
