package ar.melocoton.shared.infrastructure.security

import org.springframework.boot.context.properties.ConfigurationProperties

private const val MIN_TOKEN_LENGTH = 32

/**
 * The secret the scheduler sends to call the job endpoints (D-55), from `melocoton.jobs.service-token`
 * in application.yml (the `JOBS_SERVICE_TOKEN` variable). The application does not start without it.
 *
 * @param serviceToken at least [MIN_TOKEN_LENGTH] characters, so it cannot be guessed.
 */
@ConfigurationProperties("melocoton.jobs")
data class ServiceTokenProperties(val serviceToken: String) {
    init {
        require(serviceToken.length >= MIN_TOKEN_LENGTH) {
            "JOBS_SERVICE_TOKEN must have at least $MIN_TOKEN_LENGTH characters (it has ${serviceToken.length})"
        }
    }

    /** Keeps the secret out of logs and error pages. */
    override fun toString() = "ServiceTokenProperties(serviceToken=***)"
}
