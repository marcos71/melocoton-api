package ar.melocoton.assistant.infrastructure.persistence

import ar.melocoton.assistant.application.port.AiCallRepository
import ar.melocoton.assistant.domain.AiCallResult
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.WorkshopTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** The `ai_call` adapter against the test database; each test is rolled back. */
@SpringBootTest
@Transactional
class AiCallRepositoryJpaTest(
    @Autowired private val calls: AiCallRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val at = Instant.parse("2026-12-10T15:00:00Z")
    private val monthStart = LocalDate.of(2026, 12, 1).atStartOfDay(WorkshopTime.ZONE).toInstant()
    private val monthEnd = LocalDate.of(2027, 1, 1).atStartOfDay(WorkshopTime.ZONE).toInstant()

    private fun student() = fixtures.monthlyStudent()

    private fun finish(id: Long, result: AiCallResult = AiCallResult.OK) =
        calls.finish(id, "gemini-flash", 120, 80, BigDecimal("0.000123"), 950, result, retries = 1)

    @Test
    fun `RF69_rowHasModelTokensCostLatencyResultRetries`() {
        val student = student()
        val id = calls.insert(student, at, model = "gemini-flash", result = AiCallResult.IN_PROGRESS)

        assertThat(finish(id)).isTrue()

        val call = calls.findCountingInMonth(student, monthStart, monthEnd).single()
        assertThat(call.id).isEqualTo(id)
        assertThat(call.studentId).isEqualTo(student)
        assertThat(call.createdAt).isEqualTo(at)
        assertThat(call.model).isEqualTo("gemini-flash")
        assertThat(call.inputTokens).isEqualTo(120)
        assertThat(call.outputTokens).isEqualTo(80)
        assertThat(call.costUsd).isEqualByComparingTo("0.000123")
        assertThat(call.latencyMs).isEqualTo(950)
        assertThat(call.result).isEqualTo(AiCallResult.OK)
        assertThat(call.retries).isEqualTo(1)
    }

    @Test
    fun `RF69_aiCallHasNoTextColumns`() {
        val columns = jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name = 'ai_call' AND table_schema = current_schema()",
            String::class.java,
        )

        assertThat(columns).containsExactlyInAnyOrder(
            "id", "student_id", "created_at", "model", "input_tokens", "output_tokens", "cost_usd", "latency_ms", "result", "retries",
        )
    }

    @Test
    fun `RF68_finishOnlyChangesInProgress`() {
        val id = calls.insert(student(), at, model = "gemini-flash", result = AiCallResult.IN_PROGRESS)

        assertThat(finish(id, AiCallResult.OK)).isTrue()
        assertThat(finish(id, AiCallResult.DEGRADED_PROVIDER)).isFalse()
        assertThat(jdbc.queryForObject("SELECT result FROM ai_call WHERE id = ?", String::class.java, id)).isEqualTo("OK")
    }

    @Test
    fun `RF68_findCountingLeavesOutRejectedAndModellessDegradedRows`() {
        val student = student()
        calls.insert(student, at, null, AiCallResult.REJECTED_QUOTA)
        calls.insert(student, at, null, AiCallResult.DEGRADED_BUDGET)
        calls.insert(student, at, "gemini-flash", AiCallResult.DEGRADED_PROVIDER)
        calls.insert(student, at, null, AiCallResult.IN_PROGRESS)

        val results = calls.findCountingInMonth(student, monthStart, monthEnd).map { it.result }

        assertThat(results).containsExactly(AiCallResult.DEGRADED_PROVIDER, AiCallResult.IN_PROGRESS)
    }

    @Test
    fun `RN21_closeInterruptedOnlyClosesStaleRows`() {
        val student = student()
        val stale = calls.insert(student, at.minusSeconds(600), "gemini-flash", AiCallResult.IN_PROGRESS)
        val fresh = calls.insert(student, at, "gemini-flash", AiCallResult.IN_PROGRESS)
        val done = calls.insert(student, at.minusSeconds(600), "gemini-flash", AiCallResult.OK)

        assertThat(calls.closeInterrupted(at.minusSeconds(120))).isEqualTo(1)

        fun resultOf(id: Long) = jdbc.queryForObject("SELECT result FROM ai_call WHERE id = ?", String::class.java, id)
        assertThat(resultOf(stale)).isEqualTo("DEGRADED_PROVIDER")
        assertThat(resultOf(fresh)).isEqualTo("IN_PROGRESS")
        assertThat(resultOf(done)).isEqualTo("OK")
    }

    @Test
    fun `RF68_spendSumsAllStudentsOfTheMonth`() {
        val first = calls.insert(student(), monthStart, "m", AiCallResult.IN_PROGRESS) // 00:00 BA = 03:00 UTC, inside
        val second = calls.insert(student(), monthEnd.minusSeconds(1), "m", AiCallResult.IN_PROGRESS)
        val nextMonth = calls.insert(student(), monthEnd, "m", AiCallResult.IN_PROGRESS) // 1st at 00:00 BA, outside
        val previousMonth = calls.insert(student(), monthStart.minusSeconds(1), "m", AiCallResult.IN_PROGRESS)
        listOf(first, second, nextMonth, previousMonth).forEach {
            calls.finish(it, "m", 1, 1, BigDecimal("1.500000"), 10, AiCallResult.OK, 0)
        }

        assertThat(monthStart).isEqualTo(Instant.parse("2026-12-01T03:00:00Z"))
        assertThat(calls.spendUsd(monthStart, monthEnd)).isEqualByComparingTo("3.000000")
    }

    @Test
    fun `RF68_spendIgnoresRowsThatNeverCalledTheProvider`() {
        val student = student()
        val called = calls.insert(student, monthStart, "m", AiCallResult.IN_PROGRESS)
        calls.finish(called, "m", 1, 1, BigDecimal("2.000000"), 10, AiCallResult.OK, 0)
        calls.insert(student, monthStart, null, AiCallResult.REJECTED_QUOTA)
        calls.insert(student, monthStart, null, AiCallResult.DEGRADED_BUDGET)

        assertThat(calls.spendUsd(monthStart, monthEnd)).isEqualByComparingTo("2.000000")
    }

    @Test
    fun `RF68_spendIsZeroWhenThereAreNoCalls`() {
        assertThat(calls.spendUsd(monthStart, monthEnd)).isEqualByComparingTo(BigDecimal.ZERO)
    }

    @Test
    fun `RF68_findCountingRespectsTheBuenosAiresMonthBoundary`() {
        val student = student()
        // 2027-01-01 01:00 BA is January in Buenos Aires but still 2027-01-01 04:00 UTC: outside December.
        calls.insert(student, Instant.parse("2027-01-01T04:00:00Z"), "m", AiCallResult.OK)
        calls.insert(student, Instant.parse("2026-12-01T03:30:00Z"), "m", AiCallResult.OK)

        assertThat(calls.findCountingInMonth(student, monthStart, monthEnd)).hasSize(1)
    }
}
