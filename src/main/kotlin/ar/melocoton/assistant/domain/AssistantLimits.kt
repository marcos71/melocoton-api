package ar.melocoton.assistant.domain

import ar.melocoton.shared.domain.WorkshopTime
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.math.max
import kotlin.math.min

/** Usage of one student in one month. [inProgress] is true when a query has not finished (and is not stale). */
data class MonthlyUsage(val usefulQueries: Int, val providerCalls: Int, val inProgress: Boolean)

/** The decision on a new query (CU-IA1 step 2). */
sealed interface Admission {
    data object Admitted : Admission
    data class OverLimit(val renewsOn: LocalDate) : Admission
    data object BudgetExhausted : Admission
}

/** Monthly quotas and budget of the assistant (RN-22, RF-68, D-53). Pure: the caller passes the clock. */
object AssistantLimits {
    const val USEFUL_QUERIES_PER_MONTH = 10
    const val PROVIDER_CALLS_PER_MONTH = 20
    val MONTHLY_BUDGET_USD: BigDecimal = BigDecimal("10.00")
    const val DEFAULT_IDEA_COUNT = 3
    const val MAX_IDEA_COUNT = 5

    private val USEFUL_RESULTS = setOf(AiCallResult.OK, AiCallResult.IN_PROGRESS)

    /** A useful query is one that answered or is still being answered; a call is any that reached the provider. */
    fun monthlyUsage(calls: List<AiCall>, now: Instant): MonthlyUsage {
        val effective = calls.map { it to it.effectiveResult(now) }
        return MonthlyUsage(
            usefulQueries = effective.count { (_, result) -> result in USEFUL_RESULTS },
            providerCalls = calls.count { it.calledProvider },
            inProgress = effective.any { (_, result) -> result == AiCallResult.IN_PROGRESS },
        )
    }

    /** In the order of CU-IA1 step 2: a query in progress, then the quotas, then the budget. */
    fun admit(usage: MonthlyUsage, monthlySpendUsd: BigDecimal, today: LocalDate): Admission {
        if (usage.inProgress) throw QueryInProgress()
        return when {
            usage.usefulQueries >= USEFUL_QUERIES_PER_MONTH || usage.providerCalls >= PROVIDER_CALLS_PER_MONTH ->
                Admission.OverLimit(renewsOn(today))
            budgetExhausted(monthlySpendUsd) -> Admission.BudgetExhausted
            else -> Admission.Admitted
        }
    }

    /** The assistant answers with the model only when one is configured and the month's budget is not spent (DI-257 P3). */
    fun isAvailable(monthlySpendUsd: BigDecimal, modelConfigured: Boolean): Boolean =
        modelConfigured && !budgetExhausted(monthlySpendUsd)

    private fun budgetExhausted(monthlySpendUsd: BigDecimal): Boolean = monthlySpendUsd.compareTo(MONTHLY_BUDGET_USD) >= 0

    fun renewsOn(today: LocalDate): LocalDate = today.withDayOfMonth(1).plusMonths(1)

    /** The month of [today] in the workshop zone as `[from, to)` instants, to read what the month holds (persistence is in UTC). */
    fun monthBounds(today: LocalDate): Pair<Instant, Instant> =
        today.withDayOfMonth(1).atStartOfDay(WorkshopTime.ZONE).toInstant() to renewsOn(today).atStartOfDay(WorkshopTime.ZONE).toInstant()

    /**
     * DI-257 (7): queries left this month. [usage] does not hold the query that has just finished: [usefulNow] adds it as a
     * useful query and [calledProviderNow] as a provider call (a degraded query that reached the provider only uses a call).
     */
    fun remainingQueries(usage: MonthlyUsage, usefulNow: Boolean, calledProviderNow: Boolean): Int = max(
        0,
        min(
            USEFUL_QUERIES_PER_MONTH - usage.usefulQueries - usefulNow.toInt(),
            PROVIDER_CALLS_PER_MONTH - usage.providerCalls - calledProviderNow.toInt(),
        ),
    )

    private fun Boolean.toInt() = if (this) 1 else 0
}
