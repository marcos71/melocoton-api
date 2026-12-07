package ar.melocoton.students.infrastructure.persistence

import ar.melocoton.students.application.port.StudentAuditRepository
import ar.melocoton.students.domain.StudentAuditEntry
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Adapter of [StudentAuditRepository]: a plain insert, because the table is insert-only (the API role has no UPDATE on it). */
@Repository
class StudentAuditRepositoryJdbc(private val jdbc: JdbcTemplate) : StudentAuditRepository {

    override fun append(entry: StudentAuditEntry) {
        jdbc.update(
            """INSERT INTO student_audit (student_id, event, occurred_at, user_id, withdrawal_request_id, reason,
                                          enrollment_type, closed_span_start, closed_span_end, withdrawal_effective_date)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            entry.studentId,
            entry.event.name,
            OffsetDateTime.ofInstant(entry.occurredAt, ZoneOffset.UTC),
            entry.userId,
            entry.withdrawalRequestId,
            entry.reason,
            entry.enrollmentType?.name,
            entry.closedSpan?.start,
            entry.closedSpan?.end,
            entry.withdrawalEffectiveDate,
        )
    }
}
