package ar.melocoton.assistant.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class AiCallTest {
    private val created = Instant.parse("2026-12-10T12:00:00Z")

    private fun call(result: AiCallResult, model: String? = "gemini") = AiCall(
        id = 1, studentId = 1, createdAt = created, model = model, inputTokens = 0, outputTokens = 0,
        costUsd = BigDecimal.ZERO, latencyMs = null, result = result, retries = 0,
    )

    @Test
    fun `RF68_staleInProgressReadsAsDegradedProvider`() {
        val call = call(AiCallResult.IN_PROGRESS)

        assertThat(call.effectiveResult(created.plus(AiCall.STALE_AFTER).minusSeconds(1))).isEqualTo(AiCallResult.IN_PROGRESS)
        assertThat(call.effectiveResult(created.plus(AiCall.STALE_AFTER))).isEqualTo(AiCallResult.DEGRADED_PROVIDER)
    }

    @Test
    fun `RF68_finishedResultsAreNeverChangedByAge`() {
        val call = call(AiCallResult.OK)

        assertThat(call.effectiveResult(created.plusSeconds(86_400))).isEqualTo(AiCallResult.OK)
    }

    @Test
    fun `RF68_calledProviderDependsOnTheModel`() {
        assertThat(call(AiCallResult.OK).calledProvider).isTrue()
        assertThat(call(AiCallResult.REJECTED_QUOTA, model = null).calledProvider).isFalse()
    }

    @Test
    fun `RF69_costRoundsToSixDecimals`() {
        val pricing = AiPricing(BigDecimal("0.15"), BigDecimal("0.60"))

        // 0.15 * 1 / 1e6 + 0.60 * 1 / 1e6 = 0.00000075 -> 0.000001
        assertThat(pricing.cost(1, 1)).isEqualByComparingTo("0.000001")
        assertThat(pricing.cost(1, 1).scale()).isEqualTo(6)
        assertThat(pricing.cost(2_000, 500)).isEqualByComparingTo("0.000600")
    }

    @Test
    fun `RF69_zeroPriceCostsZero`() {
        val cost = AiPricing(BigDecimal.ZERO, BigDecimal.ZERO).cost(1_000_000, 1_000_000)

        assertThat(cost).isEqualByComparingTo(BigDecimal.ZERO)
        assertThat(cost.scale()).isEqualTo(6)
    }
}
