package ar.melocoton.auth.infrastructure.seed

import ar.melocoton.auth.application.BootstrapLeadTeacher
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.stereotype.Component

/**
 * Creates the first lead teacher at startup from the `BOOTSTRAP_LEAD_TEACHER_*` variables (D-30), outside
 * development and test. With none of them set it does nothing; with only some it stops the start, because
 * half an account is a mistake. The variables are meant to be removed after the first start.
 *
 * Neither the email nor the password is logged (RNF-23).
 */
@Component
@Profile("!dev & !test")
class LeadTeacherBootstrapRunner(
    private val bootstrap: BootstrapLeadTeacher,
    @Value("\${melocoton.bootstrap.lead-teacher.name:}") private val name: String,
    @Value("\${melocoton.bootstrap.lead-teacher.email:}") private val email: String,
    @Value("\${melocoton.bootstrap.lead-teacher.phone:}") private val phone: String,
    @Value("\${melocoton.bootstrap.lead-teacher.password:}") private val password: String,
) : ApplicationRunner {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        val variables = mapOf(
            "BOOTSTRAP_LEAD_TEACHER_NAME" to name,
            "BOOTSTRAP_LEAD_TEACHER_EMAIL" to email,
            "BOOTSTRAP_LEAD_TEACHER_PHONE" to phone,
            "BOOTSTRAP_LEAD_TEACHER_PASSWORD" to password,
        )
        val missing = variables.filterValues { it.isBlank() }.keys
        if (missing.size == variables.size) return
        check(missing.isEmpty()) { "Incomplete lead teacher bootstrap, missing: ${missing.joinToString()}" }

        if (bootstrap.bootstrap(name, email, phone, password)) {
            log.info("Lead teacher account created. Remove the BOOTSTRAP_LEAD_TEACHER_* variables")
        } else {
            log.warn("A lead teacher already exists; remove the BOOTSTRAP_LEAD_TEACHER_* variables")
        }
    }
}
