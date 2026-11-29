package ar.melocoton.shared.infrastructure.security

import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.invoke
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher

/**
 * The job endpoints (`/api/v1/jobs`) are called by the scheduler, not by a person, so they have their own
 * chain, tried before the one of [SecurityConfig]: only the service token opens them (D-55). There is no
 * `oauth2ResourceServer` here, so a user's session token never does. A missing or wrong token gets 401.
 */
@Configuration
@EnableConfigurationProperties(ServiceTokenProperties::class)
class ServiceTokenSecurityConfig {

    @Bean
    @Order(1)
    fun serviceTokenFilterChain(
        http: HttpSecurity,
        properties: ServiceTokenProperties,
        errors: SecurityErrorResponses,
    ): SecurityFilterChain {
        http {
            securityMatcher(PathPatternRequestMatcher.withDefaults().matcher("/api/v1/jobs/**"))
            csrf { disable() }
            sessionManagement { sessionCreationPolicy = SessionCreationPolicy.STATELESS }
            authorizeHttpRequests { authorize(anyRequest, hasRole("SERVICE")) }
            exceptionHandling {
                authenticationEntryPoint = errors
                accessDeniedHandler = errors
            }
            addFilterBefore<AnonymousAuthenticationFilter>(ServiceTokenFilter(properties))
        }
        return http.build()
    }
}
