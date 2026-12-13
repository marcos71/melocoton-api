package ar.melocoton.shared.infrastructure.mail

import org.springframework.http.MediaType
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import java.time.Clock
import java.time.Duration
import java.time.Instant

private const val TOKEN_URL = "https://oauth2.googleapis.com/token"
private const val REVOKED_GRANT = "invalid_grant"

/** Margin before the real expiry at which a cached token is no longer used. */
private val EXPIRY_MARGIN: Duration = Duration.ofSeconds(60)

/**
 * The refresh token was revoked or expired (Google password changed, access revoked). Retrying cannot help:
 * the operator has to renew it.
 */
class GmailAuthorizationRevokedException :
    RuntimeException("Google rejected the refresh token (invalid_grant): renew GMAIL_REFRESH_TOKEN")

/**
 * Exchanges the refresh token for the short-lived access token the Gmail API needs, and keeps it until shortly
 * before it expires. Nothing from the exchange is logged: the form and the response hold secrets.
 */
class GmailAccessTokens(
    private val restClient: RestClient,
    private val properties: GmailProperties,
    private val clock: Clock,
) {
    private class CachedToken(val value: String, val expiresAt: Instant)

    private var cached: CachedToken? = null

    /** Synchronized, so two emails sent at the same time refresh the token once. */
    @Synchronized
    fun get(): String {
        val now = clock.instant()
        cached?.takeIf { now < it.expiresAt.minus(EXPIRY_MARGIN) }?.let { return it.value }
        return refresh(now).value
    }

    /** Forgets the cached token, for when Google rejected it before its expiry. */
    @Synchronized
    fun invalidate() {
        cached = null
    }

    private fun refresh(now: Instant): CachedToken {
        val form = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "refresh_token")
            add("client_id", properties.gmail.clientId)
            add("client_secret", properties.gmail.clientSecret)
            add("refresh_token", properties.gmail.refreshToken)
        }
        val response = try {
            restClient.post().uri(TOKEN_URL).contentType(MediaType.APPLICATION_FORM_URLENCODED).body(form)
                .retrieve().body(Map::class.java)
        } catch (e: HttpClientErrorException.BadRequest) {
            if (e.getResponseBodyAs(Map::class.java)?.get("error") == REVOKED_GRANT) throw GmailAuthorizationRevokedException()
            throw e
        }
        val token = checkNotNull(response?.get("access_token") as? String) { "Google sent no access token" }
        val lifetimeSeconds = checkNotNull((response["expires_in"] as? Number)?.toLong()) { "Google sent no token lifetime" }
        return CachedToken(token, now.plusSeconds(lifetimeSeconds)).also { cached = it }
    }
}
