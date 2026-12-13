package ar.melocoton.shared.application.port

/** An email for one person. Plain text, in Spanish (DI-20). */
data class Mail(val to: String, val subject: String, val body: String)

/**
 * Sends emails (DI-13). Development and test write them to the log; production sends them through Gmail,
 * or logs an error for each one when Gmail is not configured.
 */
fun interface Mailer {
    fun send(mail: Mail)
}
