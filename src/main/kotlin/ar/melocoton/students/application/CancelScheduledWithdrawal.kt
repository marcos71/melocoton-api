package ar.melocoton.students.application

import ar.melocoton.bookings.application.FixedBookingGeneration
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.RollingWindow
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentAuditEntry
import ar.melocoton.students.domain.StudentAuditEvent
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * RF-21, DI-187: the lead teacher undoes a scheduled withdrawal. The student keeps being active and the fixed bookings
 * the scheduling cancelled are generated again, up to the rolling window. Restoring make-up bookings and requests is
 * not done (DT-03).
 *
 * Lock order: the student, then the slot of the fixed slot (every booking use case). The same student lock as the
 * job that applies the withdrawal, so exactly one of them wins.
 */
@Service
class CancelScheduledWithdrawal(
    private val students: StudentRepository,
    private val studentQueries: StudentQueries,
    private val slots: SlotRepository,
    bookings: BookingRepository,
    closures: LessonClosureRepository,
    private val audit: StudentAuditRepository,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    private val generation = FixedBookingGeneration(bookings, closures)

    /** @throws ar.melocoton.students.domain.WithdrawalNotScheduled the student has no scheduled withdrawal or it is already in effect */
    @Transactional
    fun cancel(studentId: Long, actorId: Long): StudentProfile {
        val now = WorkshopTime.now(clock)
        val today = now.toLocalDate()
        val at = clock.instant()
        val student = students.lockById(studentId) ?: throw StudentNotFound()

        student.cancelScheduledWithdrawal(today)
        students.save(student)
        audit.append(
            StudentAuditEntry(
                studentId = studentId, event = StudentAuditEvent.WITHDRAWAL_SCHEDULE_CANCELLED, occurredAt = at, userId = actorId,
                withdrawalRequestId = null, reason = null, enrollmentType = null, closedSpan = null,
            ),
        )
        if (student.hasFixedSlotToFill) {
            val slot = slots.lockById(checkNotNull(student.fixedSlotId))
            if (slot != null && slot.active) {
                generation.generate(student, slot, now, RollingWindow.endDate(today, settings.get().makeupHorizonDays))
            }
        }

        return checkNotNull(studentQueries.findProfileWithLessons(studentId, now)) { "Student $studentId disappeared" }
            .withStandingFrom(payments, settings.get().paymentDueDay, today)
    }
}
