package ar.melocoton.settings.application.port

import ar.melocoton.settings.domain.SettingChange

/** Output port for the insert-only history of parameter changes (RNF-09). */
interface SettingChangeRepository {

    fun append(changes: List<SettingChange>)
}
