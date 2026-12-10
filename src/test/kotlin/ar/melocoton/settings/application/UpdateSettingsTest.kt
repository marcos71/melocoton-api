package ar.melocoton.settings.application

import ar.melocoton.settings.application.port.SettingChangeRepository
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.settings.domain.Setting
import ar.melocoton.settings.domain.SettingChange
import ar.melocoton.settings.domain.Settings
import ar.melocoton.settings.domain.SettingsUpdate
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class UpdateSettingsTest {

    private val now = Instant.parse("2026-12-10T15:00:00Z")
    private val current = Settings(makeupHorizonDays = 60, paymentDueDay = 10, absenceMaxAgeMonths = 3, counterProposalTtlHours = 24)
    private val settings = mockk<SettingsRepository> {
        every { lock() } returns current
        every { save(any()) } just Runs
    }
    private val changes = mockk<SettingChangeRepository> { every { append(any()) } just Runs }
    private val updateSettings = UpdateSettings(settings, changes, Clock.fixed(now, ZoneOffset.UTC))

    @Test
    fun `RF54_changesAreSavedAndRecordedWithTheClockAndTheActor`() {
        val update = SettingsUpdate(paymentDueDay = 15, absenceMaxAgeMonths = null, counterProposalTtlHours = null, makeupHorizonDays = null)

        val result = updateSettings.update(update, actorId = 4)

        val expected = current.copy(paymentDueDay = 15)
        assertThat(result).isEqualTo(expected)
        verify { settings.save(expected) }
        verify { changes.append(listOf(SettingChange(Setting.PAYMENT_DUE_DAY, 10, 15, now, 4))) }
    }

    @Test
    fun `RF54_noChangeWritesNothing`() {
        val update = SettingsUpdate(paymentDueDay = 10, absenceMaxAgeMonths = null, counterProposalTtlHours = null, makeupHorizonDays = null)

        updateSettings.update(update, actorId = 4)

        verify(exactly = 0) { settings.save(any()) }
        verify(exactly = 0) { changes.append(any()) }
    }
}
