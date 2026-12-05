package ar.melocoton.students.application.port

import ar.melocoton.students.domain.StudentAuditEntry

/** Output port for the insert-only student audit (RN-09, DI-111). */
interface StudentAuditRepository {

    fun append(entry: StudentAuditEntry)
}
