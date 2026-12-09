package ar.melocoton.students.domain

import java.time.Instant
import java.time.LocalDate

enum class StudentAuditEvent { WITHDRAWAL, REACTIVATION, ENROLLMENT_CHANGE, WITHDRAWAL_SCHEDULED, WITHDRAWAL_SCHEDULE_CANCELLED }

/**
 * One row of the insert-only student audit (RN-09, DI-111). [enrollmentType] is the type after the event
 * (null for a withdrawal); [closedSpan] is the monthly span the event closes, when there is one.
 * [userId] is null only for the withdrawal the daily job applies (RN-21, DI-187); [withdrawalEffectiveDate] is
 * only set on a scheduling event.
 */
data class StudentAuditEntry(
    val studentId: Long,
    val event: StudentAuditEvent,
    val occurredAt: Instant,
    val userId: Long?,
    val withdrawalRequestId: Long?,
    val reason: String?,
    val enrollmentType: EnrollmentType?,
    val closedSpan: ClosedMonthlySpan?,
    val withdrawalEffectiveDate: LocalDate? = null,
)
