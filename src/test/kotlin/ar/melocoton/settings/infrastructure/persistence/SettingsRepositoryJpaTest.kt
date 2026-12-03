package ar.melocoton.settings.infrastructure.persistence

import ar.melocoton.settings.application.port.SettingsRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest

/** Reads the single `settings` row of the V1 seed against PostgreSQL. */
@SpringBootTest
class SettingsRepositoryJpaTest(
    @Autowired private val settings: SettingsRepository,
) {
    @Test
    fun `RN12_paymentDueDayIsReadFromSettings`() {
        assertThat(settings.get().paymentDueDay).isEqualTo(10)
    }

    @Test
    fun `RF14_makeupParametersAreReadFromTheSeed`() {
        val read = settings.get()

        assertThat(read.absenceMaxAgeMonths).isEqualTo(3)
        assertThat(read.counterProposalTtlHours).isEqualTo(24)
        assertThat(read.makeupHorizonDays).isEqualTo(60)
    }
}
