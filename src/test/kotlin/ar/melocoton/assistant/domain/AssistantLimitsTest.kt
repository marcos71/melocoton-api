package ar.melocoton.assistant.domain

import ar.melocoton.assistant.domain.AssistantLimits.admit
import ar.melocoton.assistant.domain.AssistantLimits.monthlyUsage
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

class AssistantLimitsTest {
    private val now = Instant.parse("2026-12-10T12:00:00Z")
    private val today = LocalDate.of(2026, 12, 10)
    private val noSpend = BigDecimal.ZERO

    private fun call(result: AiCallResult, model: String? = "gemini", createdAt: Instant = now.minusSeconds(3600)) = AiCall(
        id = 1, studentId = 1, createdAt = createdAt, model = model, inputTokens = 0, outputTokens = 0,
        costUsd = BigDecimal.ZERO, latencyMs = null, result = result, retries = 0,
    )

    private fun calls(count: Int, result: AiCallResult, model: String? = "gemini") = List(count) { call(result, model) }

    @Test
    fun `CP25_tenUsefulQueriesIsOverLimit`() {
        val usage = monthlyUsage(calls(10, AiCallResult.OK), now)

        assertThat(admit(usage, noSpend, today)).isEqualTo(Admission.OverLimit(LocalDate.of(2027, 1, 1)))
    }

    @Test
    fun `CP25_nineUsefulQueriesIsAdmitted`() {
        val usage = monthlyUsage(calls(9, AiCallResult.OK), now)

        assertThat(admit(usage, noSpend, today)).isEqualTo(Admission.Admitted)
    }

    @Test
    fun `CP25_twentyCallsWithEightUsefulIsOverLimit`() {
        val usage = monthlyUsage(calls(8, AiCallResult.OK) + calls(12, AiCallResult.DEGRADED_PROVIDER), now)

        assertThat(usage).isEqualTo(MonthlyUsage(usefulQueries = 8, providerCalls = 20, inProgress = false))
        assertThat(admit(usage, noSpend, today)).isInstanceOf(Admission.OverLimit::class.java)
    }

    @Test
    fun `CP27_spendOfTenIsBudgetExhausted`() {
        val usage = MonthlyUsage(0, 0, inProgress = false)

        assertThat(admit(usage, BigDecimal("10.000000"), today)).isEqualTo(Admission.BudgetExhausted)
        assertThat(admit(usage, BigDecimal("9.999999"), today)).isEqualTo(Admission.Admitted)
    }

    @Test
    fun `RF68_availableWhileTheSpendIsUnderTheBudget`() {
        assertThat(AssistantLimits.isAvailable(BigDecimal("9.999999"), modelConfigured = true)).isTrue()
    }

    @Test
    fun `CP27_notAvailableWhenTheSpendReachesTheBudget`() {
        assertThat(AssistantLimits.isAvailable(BigDecimal("10.000000"), modelConfigured = true)).isFalse()
    }

    @Test
    fun `RF68_notAvailableWithoutAConfiguredModel`() {
        assertThat(AssistantLimits.isAvailable(noSpend, modelConfigured = false)).isFalse()
    }

    @Test
    fun `CP25_overLimitIsCheckedBeforeTheBudget`() {
        val usage = MonthlyUsage(usefulQueries = 10, providerCalls = 10, inProgress = false)

        assertThat(admit(usage, BigDecimal("50"), today)).isInstanceOf(Admission.OverLimit::class.java)
    }

    @Test
    fun `CP24_inProgressQueryThrows`() {
        val usage = monthlyUsage(listOf(call(AiCallResult.IN_PROGRESS, createdAt = now.minusSeconds(10))), now)

        assertThatThrownBy { admit(usage, noSpend, today) }.isInstanceOf(QueryInProgress::class.java)
    }

    @Test
    fun `RF68_staleInProgressDoesNotBlockNorCountAsUseful`() {
        val stale = call(AiCallResult.IN_PROGRESS, createdAt = now.minus(AiCall.STALE_AFTER))

        val usage = monthlyUsage(listOf(stale), now)

        assertThat(usage).isEqualTo(MonthlyUsage(usefulQueries = 0, providerCalls = 1, inProgress = false))
        assertThat(admit(usage, noSpend, today)).isEqualTo(Admission.Admitted)
    }

    @Test
    fun `RF68_degradedRowsDoNotCountAsUseful`() {
        val usage = monthlyUsage(
            calls(3, AiCallResult.DEGRADED_PROVIDER) +
                calls(2, AiCallResult.DEGRADED_BUDGET, model = null) +
                calls(4, AiCallResult.REJECTED_QUOTA, model = null),
            now,
        )

        assertThat(usage).isEqualTo(MonthlyUsage(usefulQueries = 0, providerCalls = 3, inProgress = false))
    }

    @Test
    fun `RF68_renewsOnIsFirstOfNextMonth`() {
        assertThat(AssistantLimits.renewsOn(LocalDate.of(2026, 12, 10))).isEqualTo(LocalDate.of(2027, 1, 1))
        assertThat(AssistantLimits.renewsOn(LocalDate.of(2026, 3, 31))).isEqualTo(LocalDate.of(2026, 4, 1))
        assertThat(AssistantLimits.renewsOn(LocalDate.of(2026, 3, 1))).isEqualTo(LocalDate.of(2026, 4, 1))
    }

    @Test
    fun `RF68_remainingQueriesTakesTheTighterQuotaAndCountsTheQueryJustAnswered`() {
        val usage = MonthlyUsage(usefulQueries = 4, providerCalls = 18, inProgress = false)

        assertThat(AssistantLimits.remainingQueries(usage, usefulNow = false, calledProviderNow = false)).isEqualTo(2)
        assertThat(AssistantLimits.remainingQueries(usage, usefulNow = true, calledProviderNow = true)).isEqualTo(1)
        assertThat(AssistantLimits.remainingQueries(MonthlyUsage(10, 20, false), usefulNow = true, calledProviderNow = true)).isEqualTo(0)
    }

    @Test
    fun `RF68_aFailedCallThatReachedTheProviderLowersOnlyTheCallsSide`() {
        val usage = MonthlyUsage(usefulQueries = 2, providerCalls = 18, inProgress = false)

        // 10 - 2 = 8 useful left; 20 - 18 - 1 = 1 call left
        assertThat(AssistantLimits.remainingQueries(usage, usefulNow = false, calledProviderNow = true)).isEqualTo(1)
        assertThat(AssistantLimits.remainingQueries(MonthlyUsage(2, 5, false), usefulNow = false, calledProviderNow = true)).isEqualTo(8)
    }

    @Test
    fun `RF68_monthBoundsFollowBuenosAiresNotUtc`() {
        val (from, to) = AssistantLimits.monthBounds(LocalDate.of(2026, 12, 15))

        // 00:00 in Buenos Aires (UTC-3) is 03:00 UTC.
        assertThat(from).isEqualTo(Instant.parse("2026-12-01T03:00:00Z"))
        assertThat(to).isEqualTo(Instant.parse("2027-01-01T03:00:00Z"))
    }
}
