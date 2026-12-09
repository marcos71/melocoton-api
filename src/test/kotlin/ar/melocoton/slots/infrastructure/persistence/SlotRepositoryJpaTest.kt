package ar.melocoton.slots.infrastructure.persistence

import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.slots.application.port.SlotRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional

/** The slot adapter against the test database; each test is rolled back. */
@SpringBootTest
@Transactional
class SlotRepositoryJpaTest(
    @Autowired private val slots: SlotRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)

    @Test
    fun `RF06_saveActiveWritesTheDeactivationRightAway`() {
        val id = fixtures.slot()
        val slot = checkNotNull(slots.lockById(id))

        slot.deactivate { false }
        slots.saveActive(slot)

        assertThat(jdbc.queryForObject("SELECT active FROM slot WHERE id = ?", Boolean::class.java, id)).isFalse()
    }
}
