package ar.melocoton.assistant.application

import ar.melocoton.assistant.application.port.AiCallRepository
import ar.melocoton.assistant.application.port.AiProvider
import ar.melocoton.assistant.application.port.AiProviderOutcome
import ar.melocoton.assistant.domain.Admission
import ar.melocoton.assistant.domain.AiCallResult
import ar.melocoton.assistant.domain.AssistantLimits
import ar.melocoton.assistant.domain.DegradationReason
import ar.melocoton.assistant.domain.IdeaPrompt
import ar.melocoton.assistant.domain.IdeaQuery
import ar.melocoton.assistant.domain.IdeaSource
import ar.melocoton.assistant.domain.IdeasResult
import ar.melocoton.assistant.domain.MonthlyLimitReached
import ar.melocoton.assistant.domain.MonthlyUsage
import ar.melocoton.assistant.domain.PromptPiece
import ar.melocoton.assistant.domain.SEED_IDEAS
import ar.melocoton.pieces.application.port.PieceRepository
import ar.melocoton.pieces.domain.spanishName
import ar.melocoton.shared.application.port.TransactionRunner
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate

/**
 * CU-IA1: the student asks for ideas. Not `@Transactional`: the call to the model takes up to 26 s and must not hold
 * the student lock or a connection, so there are two short transactions around it.
 *
 * 1. Under the student lock it checks the quotas and the budget and writes the `ai_call` row, `IN_PROGRESS` for an
 *    admitted query. That row is what stops a second query at once (CP-24). The month limit is thrown only after
 *    this transaction commits, so the `REJECTED_QUOTA` row stays; a query in progress is thrown inside it, so no row is created.
 * 2. The model is called with no transaction open.
 * 3. A second transaction records the usage and the result.
 *
 * Nothing about the query, the prompt or the answer is logged or stored (RNF-23, RN-22).
 */
@Service
class RequestIdeas(
    private val students: StudentRepository,
    private val pieces: PieceRepository,
    private val calls: AiCallRepository,
    private val provider: AiProvider,
    private val transactions: TransactionRunner,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    private sealed interface Reservation {
        val callId: Long
        val usage: MonthlyUsage

        data class OverLimit(val renewsOn: LocalDate, override val callId: Long, override val usage: MonthlyUsage) : Reservation
        data class BudgetExhausted(override val callId: Long, override val usage: MonthlyUsage) : Reservation
        data class Admitted(
            override val callId: Long,
            override val usage: MonthlyUsage,
            val pieces: List<PromptPiece>,
        ) : Reservation
    }

    /**
     * @throws ar.melocoton.assistant.domain.InvalidQuery the text or the count is not valid; nothing is recorded
     * @throws StudentNotFound the student does not exist
     * @throws ar.melocoton.students.domain.StudentInactive the student is inactive
     * @throws ar.melocoton.assistant.domain.QueryInProgress the student already has a query being answered
     * @throws MonthlyLimitReached the month's queries are used; the rejection is recorded
     */
    fun request(studentId: Long, queryText: String?, count: Int?): IdeasResult {
        val query = IdeaQuery.of(queryText, count)
        return when (val reservation = transactions.inTransaction { reserve(studentId) }) {
            is Reservation.OverLimit -> throw MonthlyLimitReached(reservation.renewsOn)
            is Reservation.BudgetExhausted -> seedResult(reservation, DegradationReason.MONTHLY_BUDGET_EXHAUSTED)
            is Reservation.Admitted -> answer(reservation, IdeaPrompt.of(reservation.pieces, query))
        }
    }

    private fun reserve(studentId: Long): Reservation {
        val student = students.lockById(studentId) ?: throw StudentNotFound()
        student.requireActive()
        val now = clock.instant()
        val today = LocalDate.ofInstant(now, WorkshopTime.ZONE)
        val (from, to) = AssistantLimits.monthBounds(today)
        val usage = AssistantLimits.monthlyUsage(calls.findCountingInMonth(studentId, from, to), now)
        return when (val admission = AssistantLimits.admit(usage, calls.spendUsd(from, to), today)) {
            is Admission.OverLimit ->
                Reservation.OverLimit(admission.renewsOn, calls.insert(studentId, now, null, AiCallResult.REJECTED_QUOTA), usage)
            Admission.BudgetExhausted ->
                Reservation.BudgetExhausted(calls.insert(studentId, now, null, AiCallResult.DEGRADED_BUDGET), usage)
            Admission.Admitted -> Reservation.Admitted(
                callId = calls.insert(studentId, now, provider.model, AiCallResult.IN_PROGRESS),
                usage = usage,
                pieces = pieces.findRecentByStudent(studentId, IdeaPrompt.PROMPT_PIECES)
                    .map { PromptPiece(it.name, it.notes, it.status.spanishName()) },
            )
        }
    }

    private fun answer(reservation: Reservation.Admitted, prompt: IdeaPrompt): IdeasResult {
        val outcome = provider.requestIdeas(prompt)
        val usage = outcome.usage
        val answered = outcome as? AiProviderOutcome.Answered
        val result = if (answered != null) AiCallResult.OK else AiCallResult.DEGRADED_PROVIDER
        val recorded = transactions.inTransactionOrElse(
            onDatabaseFailure = { logRecordingFailed(reservation.callId, it); null },
        ) {
            calls.finish(
                id = reservation.callId,
                model = usage.model,
                inputTokens = usage.inputTokens,
                outputTokens = usage.outputTokens,
                costUsd = usage.costUsd,
                latencyMs = usage.latencyMs,
                result = result,
                retries = usage.retries,
            )
        }
        if (recorded == false) log.warn("The ai_call row {} was already closed when its usage was recorded", reservation.callId)
        val remaining = AssistantLimits.remainingQueries(
            reservation.usage, usefulNow = answered != null, calledProviderNow = usage.model != null,
        )
        return if (answered != null) {
            IdeasResult(reservation.callId, IdeaSource.AI, null, answered.ideas, remaining)
        } else {
            seedResult(reservation, DegradationReason.PROVIDER_UNAVAILABLE, remaining)
        }
    }

    /** The student keeps the answer; the row stays `IN_PROGRESS` until the job closes it. Only the class is logged (RNF-23). */
    private fun logRecordingFailed(callId: Long, failure: Exception) {
        log.warn("The usage of the ai_call row {} could not be recorded: {}", callId, failure.javaClass.simpleName)
    }

    private fun seedResult(
        reservation: Reservation,
        reason: DegradationReason,
        remaining: Int = AssistantLimits.remainingQueries(reservation.usage, usefulNow = false, calledProviderNow = false),
    ) = IdeasResult(reservation.callId, IdeaSource.SEED, reason, SEED_IDEAS, remaining)
}
