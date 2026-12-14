package ar.melocoton.shared.infrastructure.persistence

import ar.melocoton.shared.application.port.TransactionRunner
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionException
import org.springframework.transaction.support.TransactionTemplate

/** Adapter of [TransactionRunner] over Spring's [TransactionTemplate]. */
@Component
class SpringTransactionRunner(transactionManager: PlatformTransactionManager) : TransactionRunner {

    private val template = TransactionTemplate(transactionManager)

    // execute() is typed as nullable because a callback may return null; here it returns exactly what the block did.
    @Suppress("UNCHECKED_CAST")
    override fun <T> inTransaction(block: () -> T): T = template.execute { block() } as T

    override fun <T> inTransactionOrElse(onDatabaseFailure: (Exception) -> T, block: () -> T): T = try {
        inTransaction(block)
    } catch (e: DataAccessException) {
        onDatabaseFailure(e)
    } catch (e: TransactionException) {
        onDatabaseFailure(e)
    }
}
