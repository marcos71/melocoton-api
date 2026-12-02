package ar.melocoton.payments.domain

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
    fun `DI122_anInactivePayerHasNoStanding`() {
        val account = account("2026-09-01")
        val today = date("2026-11-19")

        assertThat(account.standingOf(active = false, monthly = true, paymentDueDay = dueDay, today = today)).isNull()
        assertThat(account.payablePeriodsOf(active = false, monthly = true, paymentDueDay = dueDay, today = today)).isEmpty()
    }

    @Test
    fun `DI121_aDropInPayerHasNoStanding`() {
        val account = MonthlyFeeAccount(emptyList(), emptySet())
        val today = date("2026-11-19")

        assertThat(account.standingOf(active = true, monthly = false, paymentDueDay = dueDay, today = today)).isNull()
        assertThat(account.payablePeriodsOf(active = true, monthly = false, paymentDueDay = dueDay, today = today)).isEmpty()
    }

    @Test
    fun `RN12_anActiveMonthlyPayerHasItsStanding`() {
        val account = account("2026-11-01")
        val today = date("2026-11-19")

        assertThat(account.standingOf(active = true, monthly = true, paymentDueDay = dueDay, today = today))
            .isEqualTo(account.standing(dueDay, today))
        assertThat(account.payablePeriodsOf(active = true, monthly = true, paymentDueDay = dueDay, today = today))
            .containsExactly(PayablePeriod(month("2026-11"), owed = true))
    }
}
