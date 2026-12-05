package ar.melocoton.auth.domain

import ar.melocoton.shared.domain.BusinessErrorKind
import ar.melocoton.shared.domain.BusinessRuleViolation

/**
 * Another account already uses the email, whatever its role or state (DI-34). When it is a student's, [studentId]
 * lets the lead teacher go to that student, who may be inactive and need a reactivation (DI-59).
 */
class EmailAlreadyUsed(student: EmailOwner? = null) : BusinessRuleViolation(
    code = "email_already_used",
    message = "Ya hay una cuenta con ese email.",
    kind = BusinessErrorKind.CONFLICT,
    details = student?.let { EmailAlreadyUsedDetails(it.studentId, it.studentName) },
)

/** `details` of `email_already_used` when the account is a student's (DI-59). */
data class EmailAlreadyUsedDetails(val studentId: Long, val studentName: String)

/** The student who owns an email that is already taken (DI-59). */
data class EmailOwner(val studentId: Long, val studentName: String)

/** The id does not belong to an assistant teacher (DI-34). */
class AssistantTeacherNotFound : BusinessRuleViolation(
    code = "not_found",
    message = "No existe ese docente secundario.",
    kind = BusinessErrorKind.NOT_FOUND,
)

/** The account is already inactive (DI-34). */
class AccountAlreadyInactive : BusinessRuleViolation(
    code = "status_conflict",
    message = "La cuenta ya está inactiva.",
    kind = BusinessErrorKind.CONFLICT,
)
