package ar.melocoton.slots.application

import ar.melocoton.shared.application.port.TransactionRunner
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.time.Clock

@ExtendWith(OutputCaptureExtension::class)
class DeactivateSlotTest {

    /** The first transaction (mark inactive) is skipped as if it had committed; the second (completion) fails. */
    private class FailingCompletion(private val failure: Exception) : TransactionRunner {
        private var calls = 0

        @Suppress("UNCHECKED_CAST")
        override fun <T> inTransaction(block: () -> T): T {
            calls++
            if (calls == 1) return Unit as T
            throw failure
        }

        override fun <T> inTransactionOrElse(onDatabaseFailure: (Exception) -> T, block: () -> T): T = inTransaction(block)
    }

    @Test
    fun `DI179_aFailedCompletionIsLoggedWithTheSlotAndRethrown`(output: CapturedOutput) {
        val failure = IllegalStateException("boom")
        val deactivate = DeactivateSlot(
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), mockk(relaxed = true), FailingCompletion(failure), Clock.systemUTC(),
        )

        assertThatThrownBy { deactivate.deactivate(42, 1) }.isSameAs(failure)

        assertThat(output.out).contains("Slot 42", "WARN")
    }
}
