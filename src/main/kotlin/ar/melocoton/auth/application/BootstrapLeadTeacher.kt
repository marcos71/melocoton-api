package ar.melocoton.auth.application

import ar.melocoton.auth.application.port.PasswordHasher
import ar.melocoton.auth.application.port.UserAccountRepository
import ar.melocoton.auth.domain.NewAccount
import ar.melocoton.auth.domain.PasswordPolicy
import ar.melocoton.shared.domain.Role
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * Creates the first lead teacher account at deployment (D-30: it is initial data from outside the system).
 * It has a password from the start, because an invitation link would need the mail to work.
 * It does nothing when a lead teacher already exists, so a restart with the variables still set is harmless.
 */
@Service
class BootstrapLeadTeacher(
    private val accounts: UserAccountRepository,
    private val passwords: PasswordHasher,
    private val clock: Clock,
) {

    /** @return true when the account was created, false when a lead teacher already existed */
    @Transactional
    fun bootstrap(name: String, email: String, phone: String, password: String): Boolean {
        if (accounts.findAllByRole(Role.LEAD_TEACHER, active = null).isNotEmpty()) return false
        PasswordPolicy.check(password)
        accounts.create(NewAccount.leadTeacher(name, email, phone, passwords.hash(password), clock.instant()))
        return true
    }
}
