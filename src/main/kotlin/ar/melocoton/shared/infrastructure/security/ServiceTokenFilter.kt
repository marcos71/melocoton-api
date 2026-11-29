package ar.melocoton.shared.infrastructure.security

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken
import org.springframework.web.filter.OncePerRequestFilter
import java.security.MessageDigest

/**
 * Authenticates the scheduler (D-55): when `Authorization: Bearer <token>` carries the service token it
 * puts a `ROLE_SERVICE` authentication in the security context. Otherwise it does nothing and the
 * authorization rule rejects the request.
 *
 * It is created by [ServiceTokenSecurityConfig] and is not a bean: Spring Boot would register a bean
 * of this type as a servlet filter for every request of the application.
 */
class ServiceTokenFilter(properties: ServiceTokenProperties) : OncePerRequestFilter() {

    private val expected = properties.serviceToken.toByteArray(Charsets.UTF_8)

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (presentedToken(request)?.let(::matches) == true) {
            SecurityContextHolder.getContext().authentication = PreAuthenticatedAuthenticationToken(
                SCHEDULER, null, listOf(SimpleGrantedAuthority(SERVICE_AUTHORITY)),
            )
        }
        chain.doFilter(request, response)
    }

    private fun presentedToken(request: HttpServletRequest): String? =
        request.getHeader(HttpHeaders.AUTHORIZATION)?.takeIf { it.startsWith(BEARER_PREFIX) }?.removePrefix(BEARER_PREFIX)

    /** Constant time, so the response time does not reveal how much of a guess was right. */
    private fun matches(token: String) = MessageDigest.isEqual(token.toByteArray(Charsets.UTF_8), expected)

    private companion object {
        const val BEARER_PREFIX = "Bearer "
        const val SCHEDULER = "scheduler"
        const val SERVICE_AUTHORITY = "ROLE_SERVICE"
    }
}
