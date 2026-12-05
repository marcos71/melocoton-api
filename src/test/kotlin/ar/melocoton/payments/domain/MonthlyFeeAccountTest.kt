package ar.melocoton.payments.domain

import ar.melocoton.shared.domain.InArrearsDetails
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

class MonthlyFeeAccountTest {

    private val dueDay = 10

    private fun date(text: String) = LocalDate.parse(text)

    private fun month(text: String) = YearMonth.parse(text)

    private fun account(start: String, vararg paid: String) =
        MonthlyFeeAccount(listOf(MonthlySpan(date(start), null)), paid.map { month(it) }.toSet())

    @Test
    fun `CP17_upToDateOnTheDueDayAndInArrearsTheDayAfter`() {
        val account = account("2026-10-01", "2026-10")

        assertThat(account.standing(dueDay, date("2026-11-10")))
            .isEqualTo(MonthlyStanding(PaymentStanding.UP_TO_DATE, emptyList()))
        assertThat(account.standing(dueDay, date("2026-11-11")))
            .isEqualTo(MonthlyStanding(PaymentStanding.IN_ARREARS, listOf(month("2026-11"))))
    }

    @Test
    fun `CP17_aStudentWhoStartsAfterTheDueDayOwesFromTheStartDate`() {
        val account = account("2026-11-15")

        assertThat(account.standing(dueDay, date("2026-11-15")).standing).isEqualTo(PaymentStanding.UP_TO_DATE)
        assertThat(account.standing(dueDay, date("2026-11-16")))
            .isEqualTo(MonthlyStanding(PaymentStanding.IN_ARREARS, listOf(month("2026-11"))))
    }

    @Test
    fun `RN12_startingOnTheDueDayFallsDueThatDay`() {
        val account = account("2026-11-10")

        assertThat(account.dueDate(month("2026-11"), account.spans.single(), dueDay)).isEqualTo(date("2026-11-10"))
        assertThat(account.standing(dueDay, date("2026-11-10")).standing).isEqualTo(PaymentStanding.UP_TO_DATE)
        assertThat(account.standing(dueDay, date("2026-11-11")).standing).isEqualTo(PaymentStanding.IN_ARREARS)
    }

    @Test
    fun `RN12_aPaidMonthIsNotOwed`() {
        val account = account("2026-10-01", "2026-10", "2026-11")

        assertThat(account.standing(dueDay, date("2026-11-19")))
            .isEqualTo(MonthlyStanding(PaymentStanding.UP_TO_DATE, emptyList()))
    }

    @Test
    fun `RN12_owedMonthsAreOldestFirst`() {
        val account = account("2026-08-01", "2026-09")

        assertThat(account.standing(dueDay, date("2026-11-19")).owedMonths)
            .containsExactly(month("2026-08"), month("2026-10"), month("2026-11"))
    }

    @Test
    fun `RN12_aStartDateInTheFutureOwesNothing`() {
        val account = account("2026-12-01")

        assertThat(account.standing(dueDay, date("2026-11-19")))
            .isEqualTo(MonthlyStanding(PaymentStanding.UP_TO_DATE, emptyList()))
    }

    @Test
    fun `DI123_theDueDayIsClampedToTheLastDayOfTheMonth`() {
        val account = account("2027-01-01")
        val february = month("2027-02")

        assertThat(account.dueDate(february, account.spans.single(), 31)).isEqualTo(date("2027-02-28"))
        assertThat(account.standing(31, date("2027-02-28")).owedMonths).containsExactly(month("2027-01"))
        assertThat(account.standing(31, date("2027-03-01")).owedMonths)
            .containsExactly(month("2027-01"), february)
    }

    @Test
    fun `DI111_monthsBetweenSpansAreNotOwed`() {
        val account = MonthlyFeeAccount(
            listOf(
                MonthlySpan(date("2026-01-01"), date("2026-02-28")),
                MonthlySpan(date("2026-06-01"), null),
            ),
            paidPeriods = emptySet(),
        )

        assertThat(account.standing(dueDay, date("2026-06-11")).owedMonths)
            .containsExactly(month("2026-01"), month("2026-02"), month("2026-06"))
        assertThat(account.billable(month("2026-04"), dueDay)).isFalse()
    }

    @Test
    fun `DI111_aMonthDueOnTheLastDayOfASpanCounts`() {
        val account = MonthlyFeeAccount(listOf(MonthlySpan(date("2026-01-01"), date("2026-03-10"))), emptySet())

        assertThat(account.billable(month("2026-03"), dueDay)).isTrue()
        assertThat(account.billable(month("2026-04"), dueDay)).isFalse()

        val endsTheDayBefore = MonthlyFeeAccount(listOf(MonthlySpan(date("2026-01-01"), date("2026-03-09"))), emptySet())
        assertThat(endsTheDayBefore.billable(month("2026-03"), dueDay)).isFalse()
    }

    @Test
    fun `DI127_payablePeriodsAreOwedMonthsPlusTheCurrentOneOldestFirst`() {
        val account = account("2026-09-01", "2026-10")

        assertThat(account.payablePeriods(dueDay, date("2026-11-05")))
            .containsExactly(PayablePeriod(month("2026-09"), owed = true), PayablePeriod(month("2026-11"), owed = false))
        assertThat(account.payablePeriods(dueDay, date("2026-11-19")))
            .containsExactly(PayablePeriod(month("2026-09"), owed = true), PayablePeriod(month("2026-11"), owed = true))
    }

    @Test
    fun `DI127_aPaidCurrentMonthIsNotPayable`() {
        val account = account("2026-10-01", "2026-10", "2026-11")

        assertThat(account.payablePeriods(dueDay, date("2026-11-05"))).isEmpty()
    }

    @Test
    fun `D49_aFutureMonthIsRejected`() {
        val account = account("2027-01-01")

        assertThatThrownBy { account.requirePayable(month("2026-12"), dueDay, date("2026-11-19")) }
            .isInstanceOf(FuturePeriod::class.java)
        assertThatThrownBy { account.requirePayable(month("2026-11"), dueDay, date("2026-11-19")) }
            .isInstanceOf(PeriodNotPayable::class.java)
    }

    @Test
    fun `DI119_aMonthBeforeTheStartIsNotPayable`() {
        val account = account("2026-11-01")

        assertThatThrownBy { account.requirePayable(month("2026-10"), dueDay, date("2026-11-19")) }
            .isInstanceOf(PeriodNotPayable::class.java)
        account.requirePayable(month("2026-11"), dueDay, date("2026-11-19"))
    }

    @Test
    fun `DI119_withoutSpansNoMonthIsPayable`() {
        val dropIn = MonthlyFeeAccount(emptyList(), emptySet())

        assertThatThrownBy { dropIn.requirePayable(month("2026-11"), dueDay, date("2026-11-19")) }
            .isInstanceOf(PeriodNotPayable::class.java)
        assertThat(dropIn.standing(dueDay, date("2026-11-19")).owedMonths).isEmpty()
        assertThat(dropIn.payablePeriods(dueDay, date("2026-11-19"))).isEmpty()
    }

    @Test
    fun `CU16_withPaidCountsTheNewPaymentInTheStanding`() {
        val account = account("2026-11-01")

        assertThat(account.withPaid(month("2026-11")).standing(dueDay, date("2026-11-19")).standing)
            .isEqualTo(PaymentStanding.UP_TO_DATE)
    }

    @Test
    fun `RN12_aSpanCannotEndBeforeItStarts`() {
        assertThatThrownBy { MonthlySpan(date("2026-03-02"), date("2026-03-01")) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `DI122_inactiveStudentHasAStandingFromItsSpans`() {
        val closed = MonthlyFeeAccount(listOf(MonthlySpan(date("2026-09-01"), date("2026-09-30"))), emptySet())
        val today = date("2026-11-19")

        assertThat(closed.standingOf(dueDay, today))
            .isEqualTo(MonthlyStanding(PaymentStanding.IN_ARREARS, listOf(month("2026-09"))))
        assertThat(closed.payablePeriodsOf(active = false, paymentDueDay = dueDay, today = today)).isEmpty()
    }

    @Test
    fun `DI121_dropInWithoutSpansHasNoStanding`() {
        val account = MonthlyFeeAccount(emptyList(), emptySet())
        val today = date("2026-11-19")

        assertThat(account.standingOf(dueDay, today)).isNull()
        assertThat(account.payablePeriodsOf(active = true, paymentDueDay = dueDay, today = today)).isEmpty()
    }

    @Test
    fun `RN12_anActiveMonthlyPayerHasItsStanding`() {
        val account = account("2026-11-01")
        val today = date("2026-11-19")

        assertThat(account.standingOf(dueDay, today)).isEqualTo(account.standing(dueDay, today))
        assertThat(account.payablePeriodsOf(active = true, paymentDueDay = dueDay, today = today))
            .containsExactly(PayablePeriod(month("2026-11"), owed = true))
    }

    // ---- spans and DI-110 (iteration 7a) ----

    @Test
    fun `DI111_monthlySpansOfAddsTheOpenSpanOnlyForAnActiveMonthlyStudent`() {
        val closed = listOf(MonthlySpan(date("2026-01-01"), date("2026-02-28")))
        val start = date("2026-11-19")

        assertThat(monthlySpansOf(closed, active = true, monthly = true, monthlyStartDate = start))
            .containsExactly(closed.single(), MonthlySpan(start, null))
        assertThat(monthlySpansOf(closed, active = false, monthly = true, monthlyStartDate = start)).isEqualTo(closed)
        assertThat(monthlySpansOf(closed, active = true, monthly = false, monthlyStartDate = null)).isEqualTo(closed)
        assertThat(monthlySpansOf(emptyList(), active = true, monthly = true, monthlyStartDate = null)).isEmpty()
    }

    @Test
    fun `DI111_inactivePeriodIsNotCharged`() {
        // Monthly from September, withdrawn on 16 October (span ends 15 October), reactivated as monthly on 20 November.
        val account = MonthlyFeeAccount(
            listOf(MonthlySpan(date("2026-09-01"), date("2026-10-15")), MonthlySpan(date("2026-11-20"), null)),
            setOf(month("2026-09"), month("2026-10")),
        )

        val standing = account.standing(dueDay, date("2026-12-01"))

        assertThat(standing.owedMonths).containsExactly(month("2026-11"))
    }

    @Test
    fun `DI111_monthDueOnTheWithdrawalDayIsNotOwed`() {
        // Withdrawn on 10 November: the span ends on the 9th, before the due date.
        val account = MonthlyFeeAccount(listOf(MonthlySpan(date("2026-10-01"), date("2026-11-09"))), setOf(month("2026-10")))

        assertThat(account.owedFromClosedSpans(dueDay, date("2026-11-20"))).isEmpty()
    }

    @Test
    fun `DI111_monthDueTheDayBeforeWithdrawalIsOwed`() {
        // Withdrawn on 11 November: the span ends on the 10th, the due date.
        val account = MonthlyFeeAccount(listOf(MonthlySpan(date("2026-10-01"), date("2026-11-10"))), setOf(month("2026-10")))

        assertThat(account.owedFromClosedSpans(dueDay, date("2026-11-20"))).containsExactly(month("2026-11"))
    }

    @Test
    fun `DI110_closedSpanDebtStaysAfterReactivation`() {
        val account = MonthlyFeeAccount(
            listOf(MonthlySpan(date("2026-08-01"), date("2026-09-30")), MonthlySpan(date("2026-11-19"), null)),
            setOf(month("2026-08")),
        )
        val today = date("2026-11-19")

        assertThat(account.owedFromClosedSpans(dueDay, today)).containsExactly(month("2026-09"))
        assertThat(account.standing(dueDay, today).owedMonths).containsExactly(month("2026-09"))
    }

    @Test
    fun `DI110_requireNoDebtFromClosedSpansListsTheMonths`() {
        val account = MonthlyFeeAccount(listOf(MonthlySpan(date("2026-08-01"), date("2026-09-30"))), setOf(month("2026-08")))

        assertThatThrownBy { account.requireNoDebtFromClosedSpans(dueDay, date("2026-11-19")) }
            .isInstanceOfSatisfying(DebtFromClosedSpans::class.java) {
                assertThat(it.code).isEqualTo("in_arrears")
                assertThat(it.details).isEqualTo(InArrearsDetails(listOf(month("2026-09"))))
                assertThat(it.message).contains("septiembre 2026").contains("de cuando era mensual")
            }
        account.withPaid(month("2026-09")).requireNoDebtFromClosedSpans(dueDay, date("2026-11-19"))
    }

    @Test
    fun `DI110_debtOfTheCurrentSpanDoesNotBlock`() {
        account("2026-09-01").requireNoDebtFromClosedSpans(dueDay, date("2026-11-19"))
    }

    @Test
    fun `CU11_currentMonthPaid`() {
        val account = account("2026-09-01", "2026-11")

        assertThat(account.currentMonthPaid(date("2026-11-19"))).isTrue()
        assertThat(account.currentMonthPaid(date("2026-12-01"))).isFalse()
    }
}
