package ar.melocoton.makeups.domain

import ar.melocoton.shared.domain.InArrearsDetails
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

class MakeupEligibilityTest {

    // Absence on 05/08: the window opens on 06/08 and closes on 05/11.
    private val from = LocalDate.of(2026, 8, 6)
    private val deadline = LocalDate.of(2026, 11, 5)

    private fun absence(recoverable: Boolean = true) = AbsenceToRecover(1, recoverable, from, deadline)

    private fun check(
        today: LocalDate = from,
        absence: AbsenceToRecover = absence(),
        owed: List<YearMonth> = emptyList(),
        entitlement: Boolean = true,
        openRequest: Boolean = false,
    ) = requireRequestable(absence, owed, entitlement, openRequest, today)

    @Test
    fun `CP05_requestingOnTheDayOfTheAbsenceIsTooRecent`() {
        assertThatThrownBy { check(today = LocalDate.of(2026, 8, 5)) }.isInstanceOf(AbsenceTooRecent::class.java)
    }

    @Test
    fun `CP05_theDayAfterAndTheLastDayAreAccepted`() {
        assertThatCode { check(today = LocalDate.of(2026, 8, 6)) }.doesNotThrowAnyException()
        assertThatCode { check(today = LocalDate.of(2026, 11, 5)) }.doesNotThrowAnyException()
    }

    @Test
    fun `CP05_theDayAfterTheDeadlineIsExpired`() {
        assertThatThrownBy { check(today = LocalDate.of(2026, 11, 6)) }.isInstanceOf(AbsenceExpired::class.java)
    }

    @Test
    fun `CP04_inArrearsIsReportedWithTheMonths`() {
        val owed = listOf(YearMonth.of(2026, 9), YearMonth.of(2026, 10))

        val error = org.junit.jupiter.api.assertThrows<InArrears> { check(owed = owed) }

        assertThat(error.code).isEqualTo("in_arrears")
        assertThat(error.details).isEqualTo(InArrearsDetails(owed))
        assertThat(error.message).contains("septiembre 2026", "octubre 2026")
    }

    @Test
    fun `RF15_entitlementNotAvailableIsRejected`() {
        assertThatThrownBy { check(entitlement = false) }.isInstanceOf(EntitlementUsed::class.java)
    }

    @Test
    fun `RF15_anOpenRequestIsRejected`() {
        assertThatThrownBy { check(openRequest = true) }.isInstanceOf(OpenRequestExists::class.java)
    }

    @Test
    fun `RF14_notRecoverableIsRejected`() {
        assertThatThrownBy { check(absence = absence(recoverable = false)) }
            .isInstanceOf(AbsenceNotRecoverable::class.java)
    }

    @Test
    fun `RF14_checksFollowTheCu07Order`() {
        val owed = listOf(YearMonth.of(2026, 9))
        val tooEarly = LocalDate.of(2026, 8, 5)
        val tooLate = LocalDate.of(2026, 11, 6)

        assertThatThrownBy { check(today = tooEarly, absence = absence(false), owed = owed) }
            .isInstanceOf(AbsenceNotRecoverable::class.java)
        assertThatThrownBy { check(today = tooEarly, owed = owed, entitlement = false) }
            .isInstanceOf(AbsenceTooRecent::class.java)
        assertThatThrownBy { check(today = tooLate, owed = owed, entitlement = false) }
            .isInstanceOf(InArrears::class.java)
        assertThatThrownBy { check(today = tooLate, entitlement = false, openRequest = true) }
            .isInstanceOf(AbsenceExpired::class.java)
        assertThatThrownBy { check(entitlement = false, openRequest = true) }
            .isInstanceOf(EntitlementUsed::class.java)
    }

    // ---- exceptional make-up (RF-63) ----

    private fun exceptional() = AbsenceToRecover(1, true, from, deadline, exceptional = true)

    @Test
    fun `RF63_exceptionalIgnoresAUsedMonthEntitlement`() {
        assertThatCode { check(absence = exceptional(), entitlement = false) }.doesNotThrowAnyException()
    }

    @Test
    fun `RF63_exceptionalStillRequiresBeingUpToDate`() {
        val owed = listOf(YearMonth.of(2026, 9))

        assertThatThrownBy { check(absence = exceptional(), owed = owed) }.isInstanceOf(InArrears::class.java)
    }

    @Test
    fun `RF63_exceptionalExpiresAtTheDeadline`() {
        assertThatCode { check(absence = exceptional(), today = deadline) }.doesNotThrowAnyException()
        assertThatThrownBy { check(absence = exceptional(), today = deadline.plusDays(1)) }
            .isInstanceOf(AbsenceExpired::class.java)
    }

    @Test
    fun `RF63_exceptionalSharesTheOpenRequestRule`() {
        assertThatThrownBy { check(absence = exceptional(), entitlement = false, openRequest = true) }
            .isInstanceOf(OpenRequestExists::class.java)
    }
}
