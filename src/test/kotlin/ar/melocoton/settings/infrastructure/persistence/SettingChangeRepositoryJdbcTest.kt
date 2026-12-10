package ar.melocoton.settings.infrastructure.persistence

import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.settings.application.port.SettingChangeRepository
import ar.melocoton.settings.domain.Setting
import ar.melocoton.settings.domain.SettingChange
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@SpringBootTest
@Transactional
class SettingChangeRepositoryJdbcTest(
    @Autowired private val changes: SettingChangeRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    @Test
    fun `RF54_aChangeIsAppendedWithPreviousNewDateAndUser`() {
        val user = SchemaFixtures(jdbc).user("LEAD_TEACHER")
        val changedAt = Instant.parse("2026-12-10T15:00:00Z")

        changes.append(listOf(SettingChange(Setting.COUNTER_PROPOSAL_TTL_HOURS, 24, 48, changedAt, user)))

        val row = jdbc.queryForMap("SELECT setting, previous_value, new_value, changed_at FROM setting_change WHERE user_id = ?", user)
        assertThat(row["setting"]).isEqualTo("counter_proposal_ttl_hours")
        assertThat(row["previous_value"]).isEqualTo("24")
        assertThat(row["new_value"]).isEqualTo("48")
        assertThat((row["changed_at"] as java.sql.Timestamp).toInstant()).isEqualTo(changedAt)
    }
}
