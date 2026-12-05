package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.PendingItems
import ar.melocoton.bookings.application.port.PendingItemsQueries
import ar.melocoton.bookings.application.port.PendingMakeupRequest
import ar.melocoton.bookings.application.port.PendingWithdrawalRequest
import ar.melocoton.bookings.domain.lastClosedLessonDate
import ar.melocoton.bookings.domain.unrecordedLookbackStart
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.Role
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/**
 * The Pendientes screen: the bookings whose attendance was never recorded in the last 30 days (DI-94, DI-95)
 * and, for the lead teacher only, the make-up and withdrawal requests that wait for her answer (DI-96, DI-154).
 * A scheduled booking whose window has closed counts without waiting for the close-attendance job (RN-21).
 */
@Service
class ListPendingItems(
    private val queries: PendingItemsQueries,
    private val makeupRequests: MakeupRequestQueries,
    private val withdrawalRequests: WithdrawalRequestQueries,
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
        if (role != Role.LEAD_TEACHER) return PendingItems(unrecorded)
        return PendingItems(unrecorded, pendingMakeupRequests(now), pendingWithdrawalRequests(now))
    }

    /** The pending withdrawal requests, oldest first (DI-96). */
    private fun pendingWithdrawalRequests(now: LocalDateTime): List<PendingWithdrawalRequest> {
        val rows = withdrawalRequests.findPending()
        val standings = standingsOf(rows.map { it.studentId }, now)
        return rows.map { PendingWithdrawalRequest(it, standings[it.studentId]) }
    }

    /** Only the effectively pending ones, in the order of DI-140; a counter-proposal waits for the student, not the teacher. */
    private fun pendingMakeupRequests(now: LocalDateTime): List<PendingMakeupRequest> {
        val rows = makeupRequests.findPending().filter { it.request.effectiveStatus(now) == MakeupRequestStatus.PENDING }
        if (rows.isEmpty()) return emptyList()
        val standings = standingsOf(rows.map { it.request.studentId }, now)
        return rows.map { PendingMakeupRequest(it, standings[it.request.studentId]) }
    }

    private fun standingsOf(studentIds: List<Long>, now: LocalDateTime): Map<Long, PaymentStanding> {
        if (studentIds.isEmpty()) return emptyMap()
        val dueDay = settings.get().paymentDueDay
        return payments.findMonthlyPayers(studentIds)
            .mapNotNull { payer -> payer.standing(dueDay, now.toLocalDate())?.let { payer.studentId to it.standing } }
            .toMap()
    }
}
