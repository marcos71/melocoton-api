package ar.melocoton.settings.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Instant

class SettingsTest {

    private val current = Settings(makeupHorizonDays = 60, paymentDueDay = 10, absenceMaxAgeMonths = 3, counterProposalTtlHours = 24)
    private val changedAt = Instant.parse("2026-12-10T15:00:00Z")

    private fun updateOf(setting: Setting, value: Int) = SettingsUpdate(
        paymentDueDay = value.takeIf { setting == Setting.PAYMENT_DUE_DAY },
        absenceMaxAgeMonths = value.takeIf { setting == Setting.ABSENCE_MAX_AGE_MONTHS },
        counterProposalTtlHours = value.takeIf { setting == Setting.COUNTER_PROPOSAL_TTL_HOURS },
        makeupHorizonDays = value.takeIf { setting == Setting.MAKEUP_HORIZON_DAYS },
    )

    @ParameterizedTest
    @EnumSource(Setting::class)
    fun `RF54_eachSettingAcceptsItsLowerAndUpperBound`(setting: Setting) {
        for (value in listOf(setting.range.first, setting.range.last)) {
            updateOf(setting, value)
        }
    }

    @ParameterizedTest
    @EnumSource(Setting::class)
    fun `RF54_zeroNegativeOrAboveTheMaximumIsRejected`(setting: Setting) {
        for (value in listOf(0, -1, setting.range.last + 1)) {
            assertThatThrownBy { updateOf(setting, value) }
                .isInstanceOfSatisfying(InvalidSettings::class.java) { assertThat(it.code).isEqualTo("validation_error") }
        }
    }

    @Test
    fun `RF54_anUpdateWithoutValuesIsRejected`() {
        assertThatThrownBy { SettingsUpdate(null, null, null, null) }.isInstanceOf(InvalidSettings::class.java)
    }

    @Test
    fun `RF54_onlyTheChangedValuesProduceAChange`() {
        val update = SettingsUpdate(paymentDueDay = 10, absenceMaxAgeMonths = 6, counterProposalTtlHours = null, makeupHorizonDays = null)

        val result = current.update(update, changedAt, userId = 7)

        assertThat(result.settings).isEqualTo(current.copy(absenceMaxAgeMonths = 6))
        assertThat(result.changes).containsExactly(
            SettingChange(Setting.ABSENCE_MAX_AGE_MONTHS, previousValue = 3, newValue = 6, changedAt = changedAt, userId = 7),
        )
    }

    @Test
    fun `RF54_theSameValuesProduceNoChange`() {
        val update = SettingsUpdate(paymentDueDay = 10, absenceMaxAgeMonths = 3, counterProposalTtlHours = 24, makeupHorizonDays = 60)

        val result = current.update(update, changedAt, userId = 7)

        assertThat(result.settings).isEqualTo(current)
        assertThat(result.changes).isEmpty()
    }
}
