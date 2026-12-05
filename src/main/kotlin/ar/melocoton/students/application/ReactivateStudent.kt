package ar.melocoton.students.application

import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.StudentAuditEntry
import ar.melocoton.students.domain.StudentAuditEvent
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * CU-02 M3, RF-46, DI-68, DI-110: the lead teacher reactivates an inactive student as monthly or drop-in. There is no
 * debt check here: the student keeps what they owe, and the debt from their closed spans blocks the fixed slot and the
 * drop-in bookings until it is paid. The student comes back without a fixed slot.
 */
@Service
class ReactivateStudent(
    private val students: StudentRepository,
    private val studentQueries: StudentQueries,
    private val audit: StudentAuditRepository,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    @Transactional
    fun reactivate(studentId: Long, enrollmentType: EnrollmentType, actorId: Long): StudentProfile {
        val now = WorkshopTime.now(clock)
        val student = students.lockById(studentId) ?: throw StudentNotFound()
        student.reactivate(enrollmentType, now.toLocalDate())
        students.save(student)
        audit.append(
            StudentAuditEntry(
                studentId = studentId, event = StudentAuditEvent.REACTIVATION, occurredAt = clock.instant(), userId = actorId,
                withdrawalRequestId = null, reason = null, enrollmentType = enrollmentType, closedSpan = null,
            ),
        )
        return checkNotNull(studentQueries.findProfileWithLessons(studentId, now)) { "Student $studentId disappeared" }
            .withStandingFrom(payments, settings.get().paymentDueDay, now.toLocalDate())
    }
}
