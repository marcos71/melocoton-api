package ar.melocoton.jobs.application

import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.schema.SchemaFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant

/** The RN-21 job of the assistant against the test database; each test is rolled back. The clock is fixed at 2026-11-19 15:00 UTC. */
@SpringBootTest
@Transactional
@Import(FixedClockTestConfig::class)
class CloseInterruptedAiCallsTest(
    @Autowired private val closeInterruptedAiCalls: CloseInterruptedAiCalls,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val student = SchemaFixtures(jdbc).monthlyStudent()
    private val now = FixedClockTestConfig.NOW

    private fun call(createdAt: Instant, result: String) = jdbc.queryForObject(
        "INSERT INTO ai_call (student_id, created_at, model, result) VALUES (?, ?, 'fake-model', ?) RETURNING id",
        Long::class.java, student, Timestamp.from(createdAt), result,
    )!!

    private fun resultOf(id: Long) = jdbc.queryForObject("SELECT result FROM ai_call WHERE id = ?", String::class.java, id)

    @Test
    fun `RN21_staleInProgressBecomesDegradedProvider`() {
        val stale = call(now.minus(Duration.ofMinutes(5)), "IN_PROGRESS")
        val fresh = call(now.minusSeconds(30), "IN_PROGRESS")
        val finished = call(now.minus(Duration.ofMinutes(5)), "OK")

        val result = closeInterruptedAiCalls.close()

        assertThat(result.affected).isEqualTo(1)
        assertThat(result.ranAt).isEqualTo(now)
        assertThat(resultOf(stale)).isEqualTo("DEGRADED_PROVIDER")
        assertThat(resultOf(fresh)).isEqualTo("IN_PROGRESS")
        assertThat(resultOf(finished)).isEqualTo("OK")
    }

    @Test
    fun `RN21_secondRunChangesNothing`() {
        call(now.minus(Duration.ofMinutes(5)), "IN_PROGRESS")
        closeInterruptedAiCalls.close()

        assertThat(closeInterruptedAiCalls.close().affected).isZero()
    }
}
