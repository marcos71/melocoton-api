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
}
