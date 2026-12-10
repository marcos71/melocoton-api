package ar.melocoton.settings.domain

import java.time.Instant

/** One row of the insert-only history of parameter changes (RF-54, RNF-09, DI-172). */
data class SettingChange(
    val setting: Setting,
    val previousValue: Int,
    val newValue: Int,
    val changedAt: Instant,
    val userId: Long,
)
