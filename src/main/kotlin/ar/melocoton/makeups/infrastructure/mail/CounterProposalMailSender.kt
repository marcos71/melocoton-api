package ar.melocoton.makeups.infrastructure.mail

import ar.melocoton.makeups.application.port.CounterProposalNotice
import ar.melocoton.makeups.application.port.CounterProposalSender
import ar.melocoton.shared.application.port.Mail
import ar.melocoton.shared.application.port.Mailer
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Writes the counter-proposal email, with the link to the PWA where the student answers (RF-57). */
@Component
class CounterProposalMailSender(
    private val mailer: Mailer,
    @Value("\${melocoton.web.base-url}") private val webBaseUrl: String,
) : CounterProposalSender {

    override fun send(notice: CounterProposalNotice) {
        mailer.send(
            Mail(
                to = notice.to,
                subject = "Tu docente te propone otra clase para recuperar",
                body = """
                    |Hola, ${notice.studentName}:
                    |
                    |Te propusieron recuperar tu clase el ${notice.proposedDate.format(DATE)} a las ${notice.startTime.format(TIME)}.
                    |
                    |Tenés tiempo de responder hasta el ${notice.expiresAt.format(DATE)} a las ${notice.expiresAt.format(TIME)}.
                    |Respondé desde la app: ${webBaseUrl.trimEnd('/')}
                """.trimMargin(),
            ),
        )
    }

    private companion object {
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", Locale.forLanguageTag("es-AR"))
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
