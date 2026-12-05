package ar.melocoton.students.application

import ar.melocoton.bookings.application.CancelledBookings
import ar.melocoton.bookings.application.FutureBookingCancellation
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.domain.RequestCloseReason
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.application.port.WithdrawalRequestRepository
import ar.melocoton.students.domain.Student
import ar.melocoton.students.domain.StudentAuditEntry
import ar.melocoton.students.domain.StudentAuditEvent
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.WithdrawalRequest
import ar.melocoton.students.domain.WithdrawalRequestNotFound
import ar.melocoton.students.domain.normalizedWithdrawalReason
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** What a withdrawal did: the student as it is now, the request it applied (if any) and what it cancelled. */
data class Withdrawal(
    val student: StudentProfile,
    val request: WithdrawalRequest?,
    val cancelled: CancelledBookings,
    val closedMakeupRequests: Int,
)

/**
 * CU-11, RF-21, RF-22, RN-09: the lead teacher withdraws a student, either directly or by applying the student's
 * request, in one transaction. The student becomes inactive and loses the fixed slot, their future bookings
 * (whose lesson has not started) are cancelled with the entitlement returned, and the open make-up request is closed.
 * Pieces, payments, absences and history stay (RN-09).
 *
 * Lock order: the student, the pending withdrawal request, the slots of the bookings by ascending id, the bookings,
 * then the make-up requests. The same student lock as the student's cancel and every booking use case, so none of
 * them can slip a new booking in while this one runs.
 */
@Service
class WithdrawStudent(
    private val students: StudentRepository,
    private val studentQueries: StudentQueries,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    makeupRequests: MakeupRequestRepository,
    private val withdrawalRequests: WithdrawalRequestRepository,
    private val audit: StudentAuditRepository,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    private val cancellation = FutureBookingCancellation(bookings, makeupRequests)

    /** Variant b: no request needed. A pending request of the student is applied too. */
    @Transactional
    fun withdraw(studentId: Long, reason: String?, actorId: Long): Withdrawal {
        val normalizedReason = normalizedWithdrawalReason(reason)
        val student = students.lockById(studentId) ?: throw StudentNotFound()
        val pending = withdrawalRequests.lockPendingByStudent(studentId)
        return applyWithdrawal(student, pending, normalizedReason ?: pending?.reason, actorId)
    }

    /** Variant a: the student asked for it; the reason is the request's. */
    @Transactional
    fun applyRequest(requestId: Long, actorId: Long): Withdrawal {
        val unlocked = withdrawalRequests.findById(requestId) ?: throw WithdrawalRequestNotFound()
        val student = students.lockById(unlocked.studentId) ?: throw StudentNotFound()
        val request = withdrawalRequests.lockById(requestId) ?: throw WithdrawalRequestNotFound()
        return applyWithdrawal(student, request, request.reason, actorId)
    }

    private fun applyWithdrawal(student: Student, request: WithdrawalRequest?, reason: String?, actorId: Long): Withdrawal {
        val now = WorkshopTime.now(clock)
        val today = now.toLocalDate()
        val at = clock.instant()

        request?.let {
            it.apply(actorId, at)
            withdrawalRequests.save(it)
        }
        val closedSpan = student.withdraw(today)

        val slotIds = bookings.findScheduledSlotIds(student.userId, today).sorted()
        val startTimes = slotIds.associateWith { checkNotNull(slots.lockById(it)) { "Slot $it of a booking disappeared" }.startTime }
        val locked = bookings.lockScheduledByStudent(student.userId, today, BookingType.entries.toSet())
        val cancelled = cancellation.cancel(locked, startTimes, CancellationReason.WITHDRAWAL, now, at)
        val closedRequest = cancellation.closeOpenRequest(student.userId, RequestCloseReason.WITHDRAWAL, now, at)

        students.save(student)
        audit.append(
            StudentAuditEntry(
                studentId = student.userId, event = StudentAuditEvent.WITHDRAWAL, occurredAt = at, userId = actorId,
                withdrawalRequestId = request?.id, reason = reason, enrollmentType = null, closedSpan = closedSpan,
            ),
        )

        val profile = checkNotNull(studentQueries.findProfileWithLessons(student.userId, now)) { "Student ${student.userId} disappeared" }
            .withStandingFrom(payments, settings.get().paymentDueDay, today)
        return Withdrawal(profile, request, cancelled, if (closedRequest) 1 else 0)
    }
}
