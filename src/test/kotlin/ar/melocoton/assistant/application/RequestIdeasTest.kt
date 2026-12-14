package ar.melocoton.assistant.application

import ar.melocoton.assistant.application.port.AiCallRepository
import ar.melocoton.assistant.application.port.AiProvider
import ar.melocoton.assistant.application.port.AiProviderOutcome
import ar.melocoton.assistant.application.port.AiUsage
import ar.melocoton.assistant.domain.AiCall
import ar.melocoton.assistant.domain.AiCallResult
import ar.melocoton.assistant.domain.DegradationReason
import ar.melocoton.assistant.domain.Idea
import ar.melocoton.assistant.domain.IdeaPrompt
import ar.melocoton.assistant.domain.IdeaSource
import ar.melocoton.assistant.domain.InvalidQuery
import ar.melocoton.assistant.domain.MonthlyLimitReached
import ar.melocoton.assistant.domain.SEED_IDEAS
import ar.melocoton.assistant.domain.Technique
import ar.melocoton.pieces.application.port.PieceRepository
import ar.melocoton.pieces.domain.Piece
import ar.melocoton.pieces.domain.PieceStatus
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.Student
import ar.melocoton.students.domain.StudentInactive
import io.mockk.clearMocks
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class RequestIdeasTest {
    private val studentId = 7L
    private val now = Instant.parse("2026-12-10T15:00:00Z")
    private val students = mockk<StudentRepository>()
    private val pieces = mockk<PieceRepository>()
    private val calls = mockk<AiCallRepository>(relaxed = true)
    private val provider = mockk<AiProvider>()
    private val transactions = object : TransactionRunner {
        var databaseFailure: Exception? = null

        override fun <T> inTransaction(block: () -> T): T = block()

        override fun <T> inTransactionOrElse(onDatabaseFailure: (Exception) -> T, block: () -> T): T =
            databaseFailure?.let(onDatabaseFailure) ?: block()
    }
    private val useCase = RequestIdeas(students, pieces, calls, provider, transactions, Clock.fixed(now, ZoneOffset.UTC))

    private val ideas = listOf(Idea("Cuenco", "Simple", Technique.PINCH))

    init {
        every { students.lockById(studentId) } returns student()
        every { pieces.findRecentByStudent(studentId, any()) } returns emptyList()
        every { provider.model } returns "gemini"
        every { calls.findCountingInMonth(studentId, any(), any()) } returns emptyList()
        every { calls.spendUsd(any(), any()) } returns BigDecimal.ZERO
        every { calls.insert(studentId, now, any(), any()) } returns 99L
        every { calls.finish(any(), any(), any(), any(), any(), any(), any(), any()) } returns true
    }

    private fun student(active: Boolean = true) = Student(studentId, EnrollmentType.DROP_IN, null, null, active)

    private fun usage(model: String? = "gemini") = AiUsage(model, 100, 50, BigDecimal("0.000300"), retries = 1, latencyMs = 800)

    private fun answered() = AiProviderOutcome.Answered(ideas, usage())

    private fun call(result: AiCallResult, model: String? = "gemini") = AiCall(
        1, studentId, now.minusSeconds(3600), model, 0, 0, BigDecimal.ZERO, null, result, 0,
    )

    @Test
    fun `RF65_okRecordsUsageAndReturnsIdeas`() {
        every { provider.requestIdeas(any()) } returns answered()

        val result = useCase.request(studentId, "una taza", 2)

        assertThat(result.callId).isEqualTo(99L)
        assertThat(result.source).isEqualTo(IdeaSource.AI)
        assertThat(result.degradationReason).isNull()
        assertThat(result.ideas).isEqualTo(ideas)
        verify { calls.insert(studentId, now, "gemini", AiCallResult.IN_PROGRESS) }
        verify { calls.finish(99L, "gemini", 100, 50, BigDecimal("0.000300"), 800, AiCallResult.OK, 1) }
    }

    @Test
    fun `RF65_answerIsReturnedEvenWhenRecordingTheUsageFails`() {
        every { provider.requestIdeas(any()) } returns answered()
        transactions.databaseFailure = RuntimeException("db")

        val result = useCase.request(studentId, "una taza", 2)

        assertThat(result.source).isEqualTo(IdeaSource.AI)
        assertThat(result.ideas).isEqualTo(ideas)
        assertThat(result.remainingQueriesThisMonth).isEqualTo(9)
    }

    @Test
    fun `CP25_overLimitRecordsRejectedAndThrows429`() {
        every { calls.findCountingInMonth(studentId, any(), any()) } returns List(10) { call(AiCallResult.OK) }

        assertThatThrownBy { useCase.request(studentId, null, null) }
            .isInstanceOfSatisfying(MonthlyLimitReached::class.java) {
                assertThat(it.details).isEqualTo(ar.melocoton.assistant.domain.AssistantLimitDetails(LocalDate.of(2027, 1, 1)))
            }

        verify { calls.insert(studentId, now, null, AiCallResult.REJECTED_QUOTA) }
        verify(exactly = 0) { provider.requestIdeas(any()) }
    }

    @Test
    fun `CP27_budgetExhaustedReturnsSeedWithoutCallingProvider`() {
        every { calls.spendUsd(any(), any()) } returns BigDecimal("10.00")

        val result = useCase.request(studentId, null, null)

        assertThat(result.source).isEqualTo(IdeaSource.SEED)
        assertThat(result.degradationReason).isEqualTo(DegradationReason.MONTHLY_BUDGET_EXHAUSTED)
        assertThat(result.ideas).isEqualTo(SEED_IDEAS)
        verify { calls.insert(studentId, now, null, AiCallResult.DEGRADED_BUDGET) }
        verify(exactly = 0) { provider.requestIdeas(any()) }
    }

    @Test
    fun `RF67_providerFailureReturnsSeedAndDoesNotConsume`() {
        every { provider.requestIdeas(any()) } returns AiProviderOutcome.Failed(usage(model = null).copy(inputTokens = 0, outputTokens = 0))

        val result = useCase.request(studentId, null, null)

        assertThat(result.source).isEqualTo(IdeaSource.SEED)
        assertThat(result.degradationReason).isEqualTo(DegradationReason.PROVIDER_UNAVAILABLE)
        assertThat(result.ideas).isEqualTo(SEED_IDEAS)
        assertThat(result.remainingQueriesThisMonth).isEqualTo(10)
        verify { calls.finish(99L, null, 0, 0, any(), any(), AiCallResult.DEGRADED_PROVIDER, any()) }
    }

    @Test
    fun `RF65_invalidQueryRecordsNothing`() {
        assertThatThrownBy { useCase.request(studentId, "a".repeat(301), null) }.isInstanceOf(InvalidQuery::class.java)
        assertThatThrownBy { useCase.request(studentId, null, 9) }.isInstanceOf(InvalidQuery::class.java)

        verify(exactly = 0) { calls.insert(any(), any(), any(), any()) }
        verify(exactly = 0) { students.lockById(any()) }
    }

    @Test
    fun `RF65_inactiveStudentIsRejected`() {
        every { students.lockById(studentId) } returns student(active = false)

        assertThatThrownBy { useCase.request(studentId, null, null) }.isInstanceOf(StudentInactive::class.java)

        verify(exactly = 0) { calls.insert(any(), any(), any(), any()) }
    }

    @Test
    fun `RF66_noPiecesSendsEmptyList`() {
        val prompt = slot<IdeaPrompt>()
        every { provider.requestIdeas(capture(prompt)) } returns answered()

        useCase.request(studentId, null, 2)

        assertThat(prompt.captured.pieces).isEmpty()
        assertThat(prompt.captured.count).isEqualTo(2)
        verify { pieces.findRecentByStudent(studentId, IdeaPrompt.PROMPT_PIECES) }
    }

    @Test
    fun `RF66_piecesGoToThePromptWithTheSpanishStatus`() {
        every { pieces.findRecentByStudent(studentId, any()) } returns
            listOf(Piece(1, studentId, "Bowl", "con asa", PieceStatus.GLAZED, voided = false))
        val prompt = slot<IdeaPrompt>()
        every { provider.requestIdeas(capture(prompt)) } returns answered()

        useCase.request(studentId, null, null)

        val piece = prompt.captured.pieces.single()
        assertThat(piece.name).isEqualTo("Bowl")
        assertThat(piece.status).isEqualTo("Esmaltada")
    }

    @Test
    fun `RF68_remainingCountsThisQueryOnlyWhenOk`() {
        every { calls.findCountingInMonth(studentId, any(), any()) } returns List(4) { call(AiCallResult.OK) }

        every { provider.requestIdeas(any()) } returns answered()
        assertThat(useCase.request(studentId, null, null).remainingQueriesThisMonth).isEqualTo(5)

        clearMocks(provider, answers = false, recordedCalls = true)
        every { provider.requestIdeas(any()) } returns AiProviderOutcome.Failed(usage())
        assertThat(useCase.request(studentId, null, null).remainingQueriesThisMonth).isEqualTo(6)
    }

    @Test
    fun `RF68_firstOfTheMonthAt0100InBuenosAiresCountsAsTheNewMonth`() {
        val firstAt0100 = Instant.parse("2026-12-01T04:00:00Z")
        val onTheFirst = RequestIdeas(students, pieces, calls, provider, transactions, Clock.fixed(firstAt0100, ZoneOffset.UTC))
        every { calls.insert(studentId, firstAt0100, any(), any()) } returns 100L
        every { provider.requestIdeas(any()) } returns answered()

        onTheFirst.request(studentId, null, null)

        verify {
            calls.findCountingInMonth(studentId, Instant.parse("2026-12-01T03:00:00Z"), Instant.parse("2027-01-01T03:00:00Z"))
        }
    }
}
