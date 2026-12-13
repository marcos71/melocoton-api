package ar.melocoton.shared.infrastructure.security

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@SpringBootTest
@AutoConfigureMockMvc
class SecurityHeadersTest(@Autowired private val mvc: MockMvc) {

    @Test
    fun `RNF06 API responses carry the security headers`() {
        mvc.get("/api/v1/health").andExpect {
            header { string("X-Content-Type-Options", "nosniff") }
            header { string("X-Frame-Options", "DENY") }
            header { string("Cache-Control", "no-cache, no-store, max-age=0, must-revalidate") }
            header { string("Referrer-Policy", "no-referrer") }
            header { string("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'") }
        }
    }

    @Test
    fun `RNF06 HSTS is sent on secure requests`() {
        mvc.get("/api/v1/health") { secure = true }.andExpect {
            header { exists("Strict-Transport-Security") }
        }
    }
}
