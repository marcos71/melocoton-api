package ar.melocoton.students.domain

import java.time.Instant

enum class StudentAuditEvent { WITHDRAWAL, REACTIVATION, ENROLLMENT_CHANGE }

/**
 * One row of the insert-only student audit (RN-09, DI-111). [enrollmentType] is the type after the event
 * (null for a withdrawal); [closedSpan] is the monthly span the event closes, when there is one.
 */
data class StudentAuditEntry(
    val studentId: Long,
    val event: StudentAuditEvent,
    val occurredAt: Instant,
    val userId: Long,
    val withdrawalRequestId: Long?,
    val reason: String?,
    val enrollmentType: EnrollmentType?,
    val closedSpan: ClosedMonthlySpan?,
)
