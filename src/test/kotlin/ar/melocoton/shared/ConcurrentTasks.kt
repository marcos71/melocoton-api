package ar.melocoton.shared

import ar.melocoton.shared.domain.BusinessRuleViolation
import org.assertj.core.api.Assertions.assertThat
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val TIMEOUT_SECONDS = 30L

/** Runs every task on its own thread, released together by a barrier, and returns how each ended. */
fun runConcurrently(tasks: List<() -> Unit>): List<Result<Unit>> {
    val barrier = CyclicBarrier(tasks.size)
    val pool = Executors.newFixedThreadPool(tasks.size)
    try {
        return tasks.map { task ->
            pool.submit<Result<Unit>> {
                barrier.await()
                runCatching { task() }
            }
        }.map { it.get(TIMEOUT_SECONDS, TimeUnit.SECONDS) }
    } finally {
        pool.shutdown()
    }
}

/** A task that runs in one transaction of its own, for use cases built by hand and so without Spring's proxy. */
fun inOwnTransaction(transactions: PlatformTransactionManager, block: () -> Unit): () -> Unit = {
    TransactionTemplate(transactions).execute { block() }
}

/** A deadlock or a lock timeout is not a business answer: every failure must be a rule of the domain. */
fun assertOnlyBusinessFailures(outcomes: List<Result<Unit>>) {
    val unexpected = outcomes.mapNotNull { it.exceptionOrNull() }.filterNot { it is BusinessRuleViolation }
    assertThat(unexpected).describedAs("failures that are not business rules: %s", unexpected).isEmpty()
}
