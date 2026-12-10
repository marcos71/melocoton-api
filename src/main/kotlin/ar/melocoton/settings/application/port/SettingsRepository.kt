package ar.melocoton.settings.application.port

import ar.melocoton.settings.domain.Settings

/** Output port for the workshop parameters (single row). */
interface SettingsRepository {

    /** The current parameters; the row always exists (V1 inserts it). */
    fun get(): Settings

    /** The current parameters with the row locked until the end of the transaction, so concurrent changes queue up. */
    fun lock(): Settings

    fun save(settings: Settings)
}
