package ar.melocoton.assistant.domain

import ar.melocoton.shared.domain.BusinessErrorKind
import ar.melocoton.shared.domain.BusinessRuleViolation
import java.time.LocalDate

/** The query text or the number of ideas is not valid (CU-IA1 2a to 2c). */
class InvalidQuery(message: String) : BusinessRuleViolation(
    code = "invalid_query",
    message = message,
    kind = BusinessErrorKind.INVALID,
)

/** The student already has a query being answered (CU-IA1 2a, CP-24). */
class QueryInProgress : BusinessRuleViolation(
    code = "query_in_progress",
    message = "Ya tenés una consulta en curso.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The student used the month's queries (RN-22, CP-25). */
class MonthlyLimitReached(renewsOn: LocalDate) : BusinessRuleViolation(
    code = "monthly_limit_reached",
    message = "Llegaste al límite de consultas de este mes.",
    kind = BusinessErrorKind.LIMIT_REACHED,
    details = AssistantLimitDetails(renewsOn),
)

/** `details` of `monthly_limit_reached` (DI-23): the day the quota renews. */
data class AssistantLimitDetails(val renewsOn: LocalDate)
