package ar.melocoton.shared.infrastructure.persistence

import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.application.port.TransactionRunner
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate

/** The runner is not wrapped in a test transaction: it has to commit and roll back on its own. */
@SpringBootTest
class SpringTransactionRunnerTest(
    @Autowired private val transactions: TransactionRunner,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)

    private fun txid() = jdbc.queryForObject("SELECT txid_current()", Long::class.java)

    @Test
    fun `DI61_eachCallRunsInItsOwnTransactionAndReturnsTheResult`() {
        val first = transactions.inTransaction { txid() }
        val second = transactions.inTransaction { txid() }

        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun `DI61_anExceptionRollsTheTransactionBackAndPropagates`() {
        var slotId: Long? = null

        assertThatThrownBy {
            transactions.inTransaction {
                slotId = fixtures.slot()
                error("boom")
            }
        }.hasMessage("boom")

        assertThat(jdbc.queryForObject("SELECT count(*) FROM slot WHERE id = ?", Int::class.java, slotId)).isZero()
    }
}
