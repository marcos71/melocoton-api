package ar.melocoton.settings.application

import ar.melocoton.settings.application.port.SettingChangeRepository
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.settings.domain.Settings
import ar.melocoton.settings.domain.SettingsUpdate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** CU-20 steps 3 and 4, RF-54: change the parameters and record each value that really changed. */
@Service
class UpdateSettings(
    private val settings: SettingsRepository,
    private val changes: SettingChangeRepository,
    private val clock: Clock,
) {

    // The lock keeps the history consistent: a second change sees the first one's values as its previous ones.
    @Transactional
    fun update(update: SettingsUpdate, actorId: Long): Settings {
        val result = settings.lock().update(update, clock.instant(), actorId)
        if (result.changes.isNotEmpty()) {
            settings.save(result.settings)
            changes.append(result.changes)
        }
        return result.settings
    }
}
