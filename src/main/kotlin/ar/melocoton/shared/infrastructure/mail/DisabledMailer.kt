package ar.melocoton.shared.infrastructure.mail

import ar.melocoton.shared.application.port.Mail
import ar.melocoton.shared.application.port.Mailer
import org.slf4j.LoggerFactory

/**
 * Production without a mail account: the API starts, but no email goes out. Each one is logged as an error
 * so the operator notices. Only the subject is logged, because the body holds the link token (DI-33, RNF-23).
 * It does not throw: sending an email is best effort for its callers.
 */
class DisabledMailer : Mailer {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun send(mail: Mail) {
        log.error("Email not sent: mail is not configured. Subject: {}", mail.subject)
    }
}
