package ar.melocoton.settings.domain

import ar.melocoton.shared.domain.BusinessErrorKind
import ar.melocoton.shared.domain.BusinessRuleViolation

/** The settings update is empty or has a value out of range (DI-196). */
class InvalidSettings(message: String) : BusinessRuleViolation(
    code = "validation_error",
    message = message,
    kind = BusinessErrorKind.INVALID,
)

internal fun Setting.outOfRangeMessage(): String = when (this) {
    Setting.PAYMENT_DUE_DAY -> "El día límite de pago tiene que estar entre ${range.first} y ${range.last}."
    Setting.ABSENCE_MAX_AGE_MONTHS ->
        "La antigüedad máxima de una ausencia tiene que estar entre ${range.first} y ${range.last} meses."
    Setting.COUNTER_PROPOSAL_TTL_HOURS ->
        "El vencimiento de una contrapropuesta tiene que estar entre ${range.first} y ${range.last} horas."
    Setting.MAKEUP_HORIZON_DAYS ->
        "El horizonte de recuperación tiene que estar entre ${range.first} y ${range.last} días."
}
