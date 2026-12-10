package ar.melocoton.settings.application

import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.settings.domain.Settings
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** CU-20 steps 1 and 2: the parameters now in force. */
@Service
class GetSettings(private val settings: SettingsRepository) {

    @Transactional(readOnly = true)
    fun get(): Settings = settings.get()
}
