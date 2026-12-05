package ar.melocoton.slots.application

import ar.melocoton.bookings.application.FutureBookingCancellation
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.firstUnstartedLessonDate
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.RequestCloseReason
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.slots.application.port.SlotDeactivationQueries
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotNotFound
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.Student
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.WithdrawalCloseReason
import ar.melocoton.students.domain.WithdrawalRequest
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

/** What the completion of a deactivation released and cancelled. */
data class SlotDeactivation(
    val slot: Slot,
    val releasedStudents: Int,
    val fixedBookings: Int,
    val dropInBookings: Int,
    val makeupBookings: Int,
    val makeupRequests: Int,
    val closedWithdrawalRequests: Int,
)

/**
 * CU-03 E2, RF-06, D-26, RN-08, DI-61, DI-65, DI-179, DI-180: the lead teacher deactivates a slot, for good. Two
 * transactions in one request. The first only marks the slot inactive, which stops every new booking, fixed
 * assignment and make-up target in it (they check the slot under its lock), so what is left to release cannot grow.
 * The second, the completion, releases the fixed students, cancels the future fixed, make-up and drop-in bookings
 * with the entitlement returned and closes the open requests that target the slot, and the pending withdrawal
 * requests of the released students, who can no longer ask for them (DI-190). It is idempotent: when it fails,
 * repeating the request finishes the job.
 *
 * Not `@Transactional`: each step is its own transaction through [TransactionRunner]. The completion locks the
 * students ascending, the withdrawal requests of the released ones and then the slot, the order of every booking use
 * case, and never holds the slot while waiting for a student.
 */
@Service
class DeactivateSlot(
    private val slots: SlotRepository,
    private val students: StudentRepository,
    private val withdrawalRequests: WithdrawalRequestRepository,
    private val bookings: BookingRepository,
    private val makeupRequests: MakeupRequestRepository,
    private val queries: SlotDeactivationQueries,
    private val transactions: TransactionRunner,
    private val clock: Clock,
) {
    private val cancellation = FutureBookingCancellation(bookings, makeupRequests)
    private val cancelledTypes = setOf(BookingType.FIXED, BookingType.MAKEUP, BookingType.DROP_IN)
    private val log = LoggerFactory.getLogger(javaClass)

    fun deactivate(slotId: Long): SlotDeactivation {
        transactions.inTransaction { markInactive(slotId) }
        return try {
            transactions.inTransaction { complete(slotId) }
        } catch (e: Exception) {
            log.warn("Slot {} is inactive but its deactivation did not complete; repeating the request finishes it", slotId, e)
            throw e
        }
    }

    private fun markInactive(slotId: Long) {
        val slot = slots.lockById(slotId) ?: throw SlotNotFound()
        slot.deactivate { queries.findImpact(slotId, firstUnstartedLessonDate(slot.startTime, clock.workshopNow())).hasLeftovers }
        slots.saveActive(slot)
    }

    private fun complete(slotId: Long): SlotDeactivation {
        val now = clock.workshopNow()
        val at = clock.instant()
        val fromDate = firstUnstartedLessonDate((slots.findById(slotId) ?: throw SlotNotFound()).startTime, now)

        val studentIds = (
            students.findIdsByFixedSlot(slotId) + bookings.findScheduledStudentIds(slotId, fromDate) +
                makeupRequests.findOpenStudentIdsTargeting(slotId)
            ).toSortedSet()
        val lockedStudents = studentIds.map { students.lockById(it) ?: throw StudentNotFound() }
        val released = lockedStudents.filter { it.fixedSlotId == slotId }
        val pendingWithdrawals = released.mapNotNull { withdrawalRequests.lockPendingByStudent(it.userId) }
        val slot = slots.lockById(slotId) ?: throw SlotNotFound()

        released.forEach {
            it.releaseFixedSlot()
            students.saveFixedSlot(it)
        }
        val closedWithdrawals = closeWithdrawalRequests(pendingWithdrawals, released, at)
        val locked = bookings.lockScheduledBySlot(slotId, fromDate, cancelledTypes)
        val cancelled = cancellation.cancel(locked, mapOf(slotId to slot.startTime), CancellationReason.SLOT_DEACTIVATED, now, at)
        val closedRequests = studentIds.count {
            cancellation.closeOpenRequest(it, RequestCloseReason.SLOT_DEACTIVATED, now, at, onlyTargeting = slotId)
        }
        return SlotDeactivation(slot, released.size, cancelled.fixed, cancelled.dropIn, cancelled.makeup, closedRequests, closedWithdrawals)
    }

    private fun closeWithdrawalRequests(requests: List<WithdrawalRequest>, released: List<Student>, at: Instant): Int {
        val releasedById = released.associateBy { it.userId }
        return requests.count {
            val closed = it.closeIfNoLongerRequestable(releasedById.getValue(it.studentId), WithdrawalCloseReason.SLOT_DEACTIVATED, at)
            if (closed) withdrawalRequests.save(it)
            closed
        }
    }
}
