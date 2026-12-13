package ar.melocoton.auth.domain

import ar.melocoton.shared.domain.Role
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * An account that does not exist yet, so it has no id. It starts active. Invited accounts have no
 * password: the person defines it from the invitation link (D-11). The first lead teacher is the
 * exception: it is created with a password, because no mail can invite it (D-30).
 */
class NewAccount private constructor(
    val name: String,
    val email: String,
    val phone: String,
    val role: Role,
    val sessionsValidFrom: Instant,
    val passwordHash: String?,
) {
    val active: Boolean = true

    companion object {
        /** The first lead teacher (D-30), created at deployment with an already hashed password. */
        fun leadTeacher(name: String, email: String, phone: String, passwordHash: String, now: Instant) =
            of(name, email, phone, Role.LEAD_TEACHER, passwordHash, now)

        /** Invited assistant teacher (CU-02 D1, RF-53). The text fields are trimmed (DI-34). */
        fun assistantTeacher(name: String, email: String, phone: String, now: Instant) =
            of(name, email, phone, Role.ASSISTANT_TEACHER, passwordHash = null, now)

        /** Invited student (CU-02, RF-04, DI-46): same rules as an assistant teacher, with the student role. */
        fun student(name: String, email: String, phone: String, now: Instant) =
            of(name, email, phone, Role.STUDENT, passwordHash = null, now)

        private fun of(name: String, email: String, phone: String, role: Role, passwordHash: String?, now: Instant) = NewAccount(
            name = UserAccount.validName(name),
            email = email.trim(),
            phone = UserAccount.validPhone(phone),
            role = role,
            // PostgreSQL keeps microseconds; truncating makes the stored value equal to this one.
            sessionsValidFrom = now.truncatedTo(ChronoUnit.MICROS),
            passwordHash = passwordHash,
        )
    }
}
