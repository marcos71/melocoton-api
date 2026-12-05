package ar.melocoton.shared.application.port

/**
 * Runs a block in its own transaction. Use cases are `@Transactional` as a whole; this port exists for the few that
 * need more than one transaction in a request, such as the two steps of a slot deactivation (DI-61, DI-179).
 * The block is one transaction: it commits when it returns and rolls back when it throws. When the caller already
 * has a transaction (a test wrapped in one, for instance) the block joins it.
 */
interface TransactionRunner {

    fun <T> inTransaction(block: () -> T): T
}
