package ar.melocoton.settings.infrastructure.persistence

import ar.melocoton.settings.application.port.SettingChangeRepository
import ar.melocoton.settings.domain.SettingChange
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Adapter of [SettingChangeRepository]: a plain insert, because the table is insert-only (the API role has no UPDATE on it). */
@Repository
class SettingChangeRepositoryJdbc(private val jdbc: JdbcTemplate) : SettingChangeRepository {

    override fun append(changes: List<SettingChange>) {
        changes.forEach { change ->
            jdbc.update(
                "INSERT INTO setting_change (setting, previous_value, new_value, changed_at, user_id) VALUES (?, ?, ?, ?, ?)",
                change.setting.name.lowercase(),
                change.previousValue.toString(),
                change.newValue.toString(),
                OffsetDateTime.ofInstant(change.changedAt, ZoneOffset.UTC),
                change.userId,
            )
        }
    }
}
