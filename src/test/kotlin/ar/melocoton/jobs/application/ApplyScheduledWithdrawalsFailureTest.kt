package ar.melocoton.jobs.application

import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.students.application.port.StudentRepository
import io.mockk.every
import io.mockk.mockk
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.time.Clock

@ExtendWith(OutputCaptureExtension::class)
class ApplyScheduledWithdrawalsFailureTest {

    /** Counts the calls without running the block; the call number [failingCall] throws [failure], the others "withdraw one". */
    private class FailingOnCall(private val failingCall: Int, private val failure: Exception) : TransactionRunner {
        var calls = 0
            private set

        @Suppress("UNCHECKED_CAST")
        override fun <T> inTransaction(block: () -> T): T {
            calls++
            if (calls == failingCall) throw failure
            return 1 as T
        }

        override fun <T> inTransactionOrElse(onDatabaseFailure: (Exception) -> T, block: () -> T): T = inTransaction(block)
    }

    @Test
    fun `RN21_DI187_aFailingStudentDoesNotStopTheOthers`(output: CapturedOutput) {
        val failure = IllegalStateException("boom")
        val transactions = FailingOnCall(failingCall = 2, failure = failure)
        val students = mockk<StudentRepository>()
        every { students.findIdsWithWithdrawalDue(any()) } returns listOf(1L, 2L, 3L)
        val job = ApplyScheduledWithdrawals(
            students, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            transactions, Clock.systemUTC(),
        )

        assertThatThrownBy { job.apply() }.isSameAs(failure)

        assertThat(transactions.calls).isEqualTo(3)
        assertThat(output.out).contains("student 2", "WARN", "affected=2 failed=1")
    }
}
