package ar.melocoton.shared.infrastructure.persistence

import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.application.port.TransactionRunner
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.QueryTimeoutException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.CannotCreateTransactionException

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

    @Test
    fun `RF65_databaseFailureGoesToTheFallback`() {
        val failure = QueryTimeoutException("timeout")
        var received: Exception? = null

        val result = transactions.inTransactionOrElse(onDatabaseFailure = { received = it; "fallback" }) { throw failure }

        assertThat(result).isEqualTo("fallback")
        assertThat(received).isSameAs(failure)
    }

    @Test
    fun `RF65_transactionFailureGoesToTheFallback`() {
        val result = transactions.inTransactionOrElse(onDatabaseFailure = { "fallback" }) {
            throw CannotCreateTransactionException("down")
        }

        assertThat(result).isEqualTo("fallback")
    }

    @Test
    fun `RF65_otherFailuresPropagate`() {
        var fallbackCalled = false

        assertThatThrownBy {
            transactions.inTransactionOrElse(onDatabaseFailure = { fallbackCalled = true; "fallback" }) { error("boom") }
        }.hasMessage("boom")

        assertThat(fallbackCalled).isFalse()
    }
}
