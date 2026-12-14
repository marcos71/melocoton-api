package ar.melocoton.assistant.application

import ar.melocoton.assistant.application.port.AiCallRepository
import ar.melocoton.assistant.application.port.AiProvider
import ar.melocoton.assistant.domain.AssistantLimits
import ar.melocoton.assistant.domain.AssistantUsage
import ar.melocoton.shared.domain.WorkshopTime
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/**
 * The student's usage of the month (RF-68). The assistant is available when the model is configured and the
 * month's budget is not spent (DI-257 P3); it does not need an active student, it only reads.
 */
@Service
class GetAssistantUsage(
    private val calls: AiCallRepository,
    private val provider: AiProvider,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun get(studentId: Long): AssistantUsage {
        val now = clock.instant()
        val today = LocalDate.ofInstant(now, WorkshopTime.ZONE)
        val (from, to) = AssistantLimits.monthBounds(today)
        val usage = AssistantLimits.monthlyUsage(calls.findCountingInMonth(studentId, from, to), now)
        val spend = calls.spendUsd(from, to)
        return AssistantUsage(
            used = usage.usefulQueries,
            limit = AssistantLimits.USEFUL_QUERIES_PER_MONTH,
            renewsOn = AssistantLimits.renewsOn(today),
            assistantAvailable = AssistantLimits.isAvailable(spend, modelConfigured = provider.model != null),
        )
    }
}
