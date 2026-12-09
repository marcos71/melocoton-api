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
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.Student
import ar.melocoton.students.domain.StudentAuditEntry
import ar.melocoton.students.domain.StudentAuditEvent
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.WithdrawalCloseReason
import ar.melocoton.students.domain.WithdrawalRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/** The student after the change and what it cancelled. */
data class EnrollmentChange(
    val student: StudentProfile,
    val cancelled: CancelledBookings,
    val closedMakeupRequests: Int,
    val closedWithdrawalRequests: Int,
)

/**
 * CU-02 M1, RF-05, D-26, DI-136: the lead teacher changes a student's enrollment type. To drop-in, the fixed slot
 * goes and the future fixed and make-up bookings are cancelled with the entitlement returned, and the open request
 * closes, and so does the pending withdrawal request, which a drop-in student cannot have (DI-190). To monthly, the
 * future drop-in bookings are cancelled and their payments stay (DI-136). Both close or open a monthly span, which the
 * audit keeps (DI-111).
 *
 * Lock order: the student, its withdrawal request, the slots of the bookings by ascending id, the bookings, then the
 * make-up requests.
 */
@Service
class ChangeEnrollmentType(
    private val students: StudentRepository,
    private val studentQueries: StudentQueries,
    private val withdrawalRequests: WithdrawalRequestRepository,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    makeupRequests: MakeupRequestRepository,
    private val audit: StudentAuditRepository,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    private val cancellation = FutureBookingCancellation(bookings, makeupRequests)

    @Transactional
    fun change(studentId: Long, to: EnrollmentType, actorId: Long): EnrollmentChange {
        val now = WorkshopTime.now(clock)
        val today = now.toLocalDate()
        val at = clock.instant()
        val student = students.lockById(studentId) ?: throw StudentNotFound()
        val pendingWithdrawal = withdrawalRequests.lockPendingByStudent(studentId)
        val closedSpan = student.changeEnrollmentType(to, today)

        val slotIds = bookings.findScheduledSlotIds(studentId, today).sorted()
        val startTimes = slotIds.associateWith { checkNotNull(slots.lockById(it)) { "Slot $it of a booking disappeared" }.startTime }
        val toDropIn = to == EnrollmentType.DROP_IN
        val types = if (toDropIn) setOf(BookingType.FIXED, BookingType.MAKEUP) else setOf(BookingType.DROP_IN)
        val locked = bookings.lockScheduledByStudent(studentId, today, types)
        val cancelled = cancellation.cancel(locked, startTimes, CancellationReason.ENROLLMENT_CHANGE, now, at)
        val closedRequest = toDropIn && cancellation.closeOpenRequest(studentId, RequestCloseReason.ENROLLMENT_CHANGE, now, at)

        val closedWithdrawal = pendingWithdrawal != null && closeWithdrawal(pendingWithdrawal, student, at)

        students.save(student)
        audit.append(
            StudentAuditEntry(
                studentId = studentId, event = StudentAuditEvent.ENROLLMENT_CHANGE, occurredAt = at, userId = actorId,
                withdrawalRequestId = null, reason = null, enrollmentType = to, closedSpan = closedSpan,
            ),
        )
        val profile = checkNotNull(studentQueries.findProfileWithLessons(studentId, now)) { "Student $studentId disappeared" }
            .withStandingFrom(payments, settings.get().paymentDueDay, today)
        return EnrollmentChange(profile, cancelled, closedMakeupRequests = if (closedRequest) 1 else 0, closedWithdrawalRequests = if (closedWithdrawal) 1 else 0)
    }

    private fun closeWithdrawal(request: WithdrawalRequest, student: Student, at: Instant): Boolean {
        val closed = request.closeIfNoLongerRequestable(student, WithdrawalCloseReason.ENROLLMENT_CHANGE, at)
        if (closed) withdrawalRequests.save(request)
        return closed
    }
}
