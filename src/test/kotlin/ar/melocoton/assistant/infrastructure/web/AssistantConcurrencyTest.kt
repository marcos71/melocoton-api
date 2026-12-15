package ar.melocoton.assistant.infrastructure.web

import ar.melocoton.assistant.domain.Idea
import ar.melocoton.assistant.domain.Technique
import ar.melocoton.assistant.infrastructure.ai.FakeProvider
import ar.melocoton.auth.infrastructure.security.JwtSessionTokens
import ar.melocoton.bookings.FixedClockTestConfig
import io.github.resilience4j.circuitbreaker.CircuitBreaker
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import tools.jackson.databind.ObjectMapper
import java.time.Duration
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * CP-24 as in production: each request commits on its own, so this test is not wrapped in a test transaction.
 * The API role cannot delete, so the student and the rows it leaves stay in the test database.
 */
// Same annotations as AssistantEndpointTest, so both share one Spring context.
@SpringBootTest
@AutoConfigureMockMvc
@Import(FixedClockTestConfig::class)
class AssistantConcurrencyTest(
    @Autowired mvc: MockMvc,
    @Autowired private val jdbc: JdbcTemplate,
    @Autowired json: ObjectMapper,
    @Autowired tokens: JwtSessionTokens,
    @Autowired private val fake: FakeProvider,
    @Autowired private val circuitBreaker: CircuitBreaker,
) {
    private val api = AssistantApi(mvc, jdbc, json, tokens)

    @BeforeEach
    fun resetSharedState() {
        fake.reset()
        circuitBreaker.reset()
    }

    @Test
    fun `CP24_twoRequestsAtOnceOneGets409AndOneRowIsAdded`() {
        repeat(3) {
            fake.reset().answer(listOf(Idea("Cuenco", "Simple", Technique.PINCH))).delay(Duration.ofMillis(500))
            val student = api.student()
            val barrier = CyclicBarrier(2)
            val pool = Executors.newFixedThreadPool(2)

            val statuses = try {
                List(2) {
                    pool.submit<Int> {
                        barrier.await()
                        api.ask(student).andReturn().response.status
                    }
                }.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdown()
            }

            assertThat(statuses).containsExactlyInAnyOrder(200, 409)
            assertThat(api.rows(student.userId)).isEqualTo(1)
            assertThat(api.rows(student.userId, "OK")).isEqualTo(1)
            assertThat(fake.calls).isEqualTo(1)
        }
    }
}
