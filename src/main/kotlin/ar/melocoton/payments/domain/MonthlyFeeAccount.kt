package ar.melocoton.payments.domain

import java.time.LocalDate
import java.time.YearMonth

enum class PaymentStanding { UP_TO_DATE, IN_ARREARS }

/**
 * A stretch during which the student was an active monthly student (DI-111). [end] is the last day,
 * inclusive; null means the stretch is still open.
 */
data class MonthlySpan(val start: LocalDate, val end: LocalDate?) {
    init {
        require(end == null || end >= start) { "A span cannot end before it starts." }
    }

    fun contains(date: LocalDate): Boolean = date >= start && (end == null || date <= end)
}

/** The Al día / Adeuda state of a monthly student with the months that make it up (RN-12). */
data class MonthlyStanding(val standing: PaymentStanding, val owedMonths: List<YearMonth>)

/** A month that can be paid now; [owed] tells whether its due date has already passed. */
data class PayablePeriod(val period: YearMonth, val owed: Boolean)

/**
 * The monthly fees of one student: when they were a monthly student and which months are paid (RN-12).
 * The spans are the closed ones kept in `student_audit`, plus the open one of an active monthly student
 * (see [monthlySpansOf]); a student without spans has no monthly fees (DI-110, DI-111).
 *
 * Callers ask for the standing through [standingOf] and [payablePeriodsOf], which know who has none.
 */
data class MonthlyFeeAccount(val spans: List<MonthlySpan>, val paidPeriods: Set<YearMonth>) {

    /**
     * The day [month] falls due inside [span]: the due day, clamped to the length of the month (DI-123).
     * A student who starts after that day owes from the start date (RN-12).
     */
    fun dueDate(month: YearMonth, span: MonthlySpan, paymentDueDay: Int): LocalDate {
        val nominal = month.atDay(minOf(paymentDueDay, month.lengthOfMonth()))
        val startsThisMonth = YearMonth.from(span.start) == month
        return if (startsThisMonth && span.start > nominal) span.start else nominal
    }

    /** Whether the month falls due inside some span, so it is a month the student has to pay (DI-111, DI-119). */
    fun billable(month: YearMonth, paymentDueDay: Int): Boolean = dueDatesIn(month, paymentDueDay).isNotEmpty()

    /** Owed months are the billable, unpaid ones whose due date is strictly before [today] (DI-124). */
    fun standing(paymentDueDay: Int, today: LocalDate): MonthlyStanding {
        val owed = owedMonths(paymentDueDay, today)
        return MonthlyStanding(if (owed.isEmpty()) PaymentStanding.UP_TO_DATE else PaymentStanding.IN_ARREARS, owed)
    }

    /** The months owed from spans that have ended: a debt that outlives the student's monthly stretch (DI-110, DI-175). */
    fun owedFromClosedSpans(paymentDueDay: Int, today: LocalDate): List<YearMonth> =
        copy(spans = spans.filter { it.end != null }).owedMonths(paymentDueDay, today)

    /**
     * A debt from a closed span blocks the assignment of a fixed slot and of drop-in bookings until it is
     * paid; the debt of the current span does not (DI-110, DI-175).
     *
     * @throws DebtFromClosedSpans some month of a closed span is unpaid
     */
    fun requireNoDebtFromClosedSpans(paymentDueDay: Int, today: LocalDate) {
        val owed = owedFromClosedSpans(paymentDueDay, today)
        if (owed.isNotEmpty()) throw DebtFromClosedSpans(owed)
    }

    /** Whether the current month is already paid (CU-11 2c). A payment of the month is kept even if the student leaves after it. */
    fun currentMonthPaid(today: LocalDate): Boolean = YearMonth.from(today) in paidPeriods

    /** The owed months plus the current one when it is billable and unpaid, oldest first (DI-127). */
    fun payablePeriods(paymentDueDay: Int, today: LocalDate): List<PayablePeriod> {
        val owed = owedMonths(paymentDueDay, today)
        val current = YearMonth.from(today)
        val currentIsPayable = current !in owed && current !in paidPeriods && billable(current, paymentDueDay)
        val periods = owed.map { PayablePeriod(it, owed = true) } +
            if (currentIsPayable) listOf(PayablePeriod(current, owed = false)) else emptyList()
        return periods.sortedBy { it.period }
    }

    /**
     * A future month is rejected first (CP-18), then one that was never billable. A month that is
     * already paid passes: that case is the duplicate warning, not an error.
     */
    fun requirePayable(period: YearMonth, paymentDueDay: Int, today: LocalDate) {
        if (period > YearMonth.from(today)) throw FuturePeriod()
        if (!billable(period, paymentDueDay)) throw PeriodNotPayable()
    }

    fun withPaid(period: YearMonth): MonthlyFeeAccount = copy(paidPeriods = paidPeriods + period)

    private fun owedMonths(paymentDueDay: Int, today: LocalDate): List<YearMonth> {
        val first = spans.minOfOrNull { YearMonth.from(it.start) } ?: return emptyList()
        val last = YearMonth.from(today)
        return generateSequence(first) { it.plusMonths(1) }
            .takeWhile { it <= last }
            .filter { it !in paidPeriods }
            .filter { month -> dueDatesIn(month, paymentDueDay).any { it < today } }
            .toList()
    }

    private fun dueDatesIn(month: YearMonth, paymentDueDay: Int): List<LocalDate> =
        spans.map { it to dueDate(month, it, paymentDueDay) }
            .filter { (span, due) -> span.contains(due) }
            .map { (_, due) -> due }
}

/**
 * The spans of a student (DI-111): the [closed] ones from the audit, plus an open one from the start date
 * when the student is active, monthly and has a start date. A withdrawn or drop-in student has no open span.
 */
fun monthlySpansOf(closed: List<MonthlySpan>, active: Boolean, monthly: Boolean, monthlyStartDate: LocalDate?): List<MonthlySpan> =
    if (active && monthly && monthlyStartDate != null) closed + MonthlySpan(monthlyStartDate, null) else closed

/**
 * The standing of a payer, or null when it has no spans: a drop-in student who was never monthly has no monthly
 * fees (DI-121). An inactive student has one from its closed spans (DI-122).
 */
fun MonthlyFeeAccount.standingOf(paymentDueDay: Int, today: LocalDate): MonthlyStanding? =
    if (spans.isEmpty()) null else standing(paymentDueDay, today)

/** The months a payer can pay now: none without spans or when inactive (DI-112, DI-121, DI-122). */
fun MonthlyFeeAccount.payablePeriodsOf(active: Boolean, paymentDueDay: Int, today: LocalDate): List<PayablePeriod> =
    if (active && spans.isNotEmpty()) payablePeriods(paymentDueDay, today) else emptyList()
