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
import ar.melocoton.students.application.StudentWithdrawalSteps
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.FixedSlotRelease
import ar.melocoton.students.domain.Student
import ar.melocoton.students.domain.StudentAuditEntry
import ar.melocoton.students.domain.StudentAuditEvent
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
 * requests of the released students, who can no longer ask for them (DI-190). A released student with a scheduled
 * withdrawal leaves at once instead (DI-191): the withdrawal is applied in the same transaction, audited with the lead
 * teacher as actor, and their bookings in other slots and open make-up request are cancelled as in a direct
 * withdrawal. It is idempotent: when it fails, repeating the request finishes the job.
 *
 * Not `@Transactional`: each step is its own transaction through [TransactionRunner]. Lock order of the completion:
 * the students ascending, the withdrawal requests of the released ones, then this slot and the slots of the withdrawn
 * students' bookings in one ascending pass, then the bookings. Every student is locked before any slot (DI-61), so
 * it never waits for a student while holding a slot, and the slots are locked once in ascending order, as
 * [StudentWithdrawalSteps.cancelFrom] does for [ar.melocoton.students.application.WithdrawStudent]. Calling it per
 * student without locking the slots first would take this slot and then lower ids, which could deadlock against a
 * concurrent withdrawal; with them already held, its own locks do not wait. Against the job that applies scheduled
 * withdrawals and the undo of a schedule, the student lock serializes: whoever comes second reads the student again.
 */
@Service
class DeactivateSlot(
    private val slots: SlotRepository,
    private val students: StudentRepository,
    private val withdrawalRequests: WithdrawalRequestRepository,
    private val audit: StudentAuditRepository,
    private val bookings: BookingRepository,
    private val makeupRequests: MakeupRequestRepository,
    private val queries: SlotDeactivationQueries,
    private val transactions: TransactionRunner,
    private val clock: Clock,
) {
    private val cancellation = FutureBookingCancellation(bookings, makeupRequests)
    private val withdrawalSteps = StudentWithdrawalSteps(bookings, slots, makeupRequests)
    private val cancelledTypes = setOf(BookingType.FIXED, BookingType.MAKEUP, BookingType.DROP_IN)
    private val log = LoggerFactory.getLogger(javaClass)

    fun deactivate(slotId: Long, actorId: Long): SlotDeactivation {
        transactions.inTransaction { markInactive(slotId) }
        return try {
            transactions.inTransaction { complete(slotId, actorId) }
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

    private fun complete(slotId: Long, actorId: Long): SlotDeactivation {
        val now = clock.workshopNow()
        val today = now.toLocalDate()
        val at = clock.instant()
        val fromDate = firstUnstartedLessonDate((slots.findById(slotId) ?: throw SlotNotFound()).startTime, now)

        val studentIds = (
            students.findIdsByFixedSlot(slotId) + bookings.findScheduledStudentIds(slotId, fromDate) +
                makeupRequests.findOpenStudentIdsTargeting(slotId)
            ).toSortedSet()
        val lockedStudents = studentIds.map { students.lockById(it) ?: throw StudentNotFound() }
        val released = lockedStudents.filter { it.fixedSlotId == slotId }
        val pendingWithdrawals = released.mapNotNull { withdrawalRequests.lockPendingByStudent(it.userId) }

        val releases = released.associateWith { it.releaseFixedSlot(today) }
        val withdrawn = releases.filterValues { it is FixedSlotRelease.Withdrawn }.keys
        val slotsToLock = (withdrawn.flatMap { bookings.findScheduledSlotIds(it.userId, today) } + slotId).toSortedSet()
        val lockedSlots = slotsToLock.associateWith { slots.lockById(it) ?: throw SlotNotFound() }
        val slot = lockedSlots.getValue(slotId)

        releases.forEach { (student, release) -> persist(student, release, actorId, at) }
        val closedWithdrawals = closeWithdrawalRequests(pendingWithdrawals, released, at)
        val locked = bookings.lockScheduledBySlot(slotId, fromDate, cancelledTypes)
        val cancelled = cancellation.cancel(locked, mapOf(slotId to slot.startTime), CancellationReason.SLOT_DEACTIVATED, now, at)
        val closedRequests = studentIds.count {
            cancellation.closeOpenRequest(it, RequestCloseReason.SLOT_DEACTIVATED, now, at, onlyTargeting = slotId)
        }
        withdrawn.forEach { withdrawalSteps.cancelFrom(it.userId, today, requestsFrom = null, now = now, at = at) }
        return SlotDeactivation(slot, released.size, cancelled.fixed, cancelled.dropIn, cancelled.makeup, closedRequests, closedWithdrawals)
    }

    private fun persist(student: Student, release: FixedSlotRelease, actorId: Long, at: Instant) {
        when (release) {
            FixedSlotRelease.SlotOnly -> students.saveFixedSlot(student)
            is FixedSlotRelease.Withdrawn -> {
                students.save(student)
                audit.append(
                    StudentAuditEntry(
                        studentId = student.userId, event = StudentAuditEvent.WITHDRAWAL, occurredAt = at, userId = actorId,
                        withdrawalRequestId = null, reason = null, enrollmentType = null, closedSpan = release.closedSpan,
                    ),
                )
            }
        }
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
