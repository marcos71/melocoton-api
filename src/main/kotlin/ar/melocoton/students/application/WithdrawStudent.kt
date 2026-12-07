package ar.melocoton.students.application

import ar.melocoton.bookings.application.CancelledBookings
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.makeups.application.port.MakeupRequestRepository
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
import ar.melocoton.students.domain.withdrawalEffectiveDate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * What a withdrawal did: the student as it is now, the request it applied (if any) and what it cancelled.
 * [effectiveDate] is null when the withdrawal was applied now; otherwise the student attends until the day before (DI-187).
 */
data class Withdrawal(
    val student: StudentProfile,
    val request: WithdrawalRequest?,
    val cancelled: CancelledBookings,
    val closedMakeupRequests: Int,
    val effectiveDate: LocalDate? = null,
)

/**
 * CU-11, RF-21, RF-22, RN-09, DI-187: the lead teacher withdraws a student, either directly or by applying the student's
 * request, in one transaction. When the student is monthly and the current month is paid, the withdrawal is scheduled
 * for the 1st of next month: the student stays active until the daily job applies it, and only the bookings and the
 * open make-up request from that date on are cancelled. Otherwise the student becomes inactive now and loses the fixed
 * slot, their future bookings (whose lesson has not started) are cancelled with the entitlement returned, and the open
 * make-up request is closed. Pieces, payments, absences and history stay (RN-09).
 *
 * Lock order: the student, the pending withdrawal request, the slots of the bookings by ascending id, the bookings,
 * then the make-up requests. The same student lock as the student's cancel and every booking use case, so none of
 * them can slip a new booking in while this one runs. The payer is read after the student lock: a payment locks the
 * student too, so it serializes with this and the paid month it saw is the one decided on.
 */
@Service
class WithdrawStudent(
    private val students: StudentRepository,
    private val studentQueries: StudentQueries,
    slots: SlotRepository,
    bookings: BookingRepository,
    makeupRequests: MakeupRequestRepository,
    private val withdrawalRequests: WithdrawalRequestRepository,
    private val audit: StudentAuditRepository,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    private val steps = StudentWithdrawalSteps(bookings, slots, makeupRequests)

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

        val currentMonthPaid = payments.findPayer(student.userId)?.account?.currentMonthPaid(today) ?: false
        val effectiveDate = withdrawalEffectiveDate(student.enrollmentType, currentMonthPaid, today)

        request?.let {
            it.apply(actorId, at)
            withdrawalRequests.save(it)
        }
        val (cancelled, closedRequests) = if (effectiveDate == null) {
            withdrawNow(student, request, reason, actorId, now, at)
        } else {
            scheduleWithdrawal(student, request, reason, effectiveDate, actorId, now, at)
        }
        students.save(student)

        val profile = checkNotNull(studentQueries.findProfileWithLessons(student.userId, now)) { "Student ${student.userId} disappeared" }
            .withStandingFrom(payments, settings.get().paymentDueDay, today)
        return Withdrawal(profile, request, cancelled, closedRequests, effectiveDate)
    }

    private fun withdrawNow(
        student: Student, request: WithdrawalRequest?, reason: String?, actorId: Long, now: LocalDateTime, at: Instant,
    ): Pair<CancelledBookings, Int> {
        val closedSpan = student.withdraw(now.toLocalDate())
        val result = steps.cancelFrom(student.userId, now.toLocalDate(), requestsFrom = null, now = now, at = at)
        audit.append(
            StudentAuditEntry(
                studentId = student.userId, event = StudentAuditEvent.WITHDRAWAL, occurredAt = at, userId = actorId,
                withdrawalRequestId = request?.id, reason = reason, enrollmentType = null, closedSpan = closedSpan,
            ),
        )
        return result
    }

    private fun scheduleWithdrawal(
        student: Student, request: WithdrawalRequest?, reason: String?, effectiveDate: LocalDate, actorId: Long,
        now: LocalDateTime, at: Instant,
    ): Pair<CancelledBookings, Int> {
        student.scheduleWithdrawal(effectiveDate)
        val result = steps.cancelFrom(student.userId, effectiveDate, requestsFrom = effectiveDate, now = now, at = at)
        audit.append(
            StudentAuditEntry(
                studentId = student.userId, event = StudentAuditEvent.WITHDRAWAL_SCHEDULED, occurredAt = at, userId = actorId,
                withdrawalRequestId = request?.id, reason = reason, enrollmentType = null, closedSpan = null,
                withdrawalEffectiveDate = effectiveDate,
            ),
        )
        return result
    }
}
