package ar.melocoton.makeups.domain

import ar.melocoton.shared.domain.BusinessErrorKind
import ar.melocoton.shared.domain.BusinessRuleViolation
import ar.melocoton.shared.domain.InArrearsDetails
import ar.melocoton.shared.domain.inSpanish
import java.time.YearMonth

/** The booking is not a recoverable absence, nor a closed lesson with its exceptional make-up free (RN-13, RF-63, CU-07 1a). */
class AbsenceNotRecoverable : BusinessRuleViolation(
    code = "absence_not_recoverable",
    message = "Esa clase no se puede recuperar.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The request window of the absence has not opened yet (RN-14, CU-07 1b). */
class AbsenceTooRecent : BusinessRuleViolation(
    code = "absence_too_recent",
    message = "Todavía no se puede pedir la recuperación de esa ausencia: se habilita desde el día siguiente.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The request window of the absence has closed (RN-14, CU-07 3b). */
class AbsenceExpired : BusinessRuleViolation(
    code = "absence_expired",
    message = "Esa ausencia ya no se puede recuperar: pasó el plazo.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The student owes at least one past month (RN-12, CU-07 2a). */
class InArrears(owedMonths: List<YearMonth>) : BusinessRuleViolation(
    code = "in_arrears",
    message = "Tenés cuotas pendientes: ${owedMonths.joinToString(", ") { it.inSpanish() }}.",
    kind = BusinessErrorKind.CONFLICT,
    details = InArrearsDetails(owedMonths),
)

/** The make-up right of that period was already used (RN-07, CU-07 3a). */
class EntitlementUsed : BusinessRuleViolation(
    code = "entitlement_used",
    message = "Ya usaste la recuperación de este período.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The student already has a pending or counter-proposed request (RN-07). */
class OpenRequestExists : BusinessRuleViolation(
    code = "open_request_exists",
    message = "Ya tenés una solicitud de recuperación abierta.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The requested lesson cannot be a make-up target (RN-18, DI-146). */
class InvalidTarget(message: String) : BusinessRuleViolation(
    code = "invalid_target",
    message = message,
    kind = BusinessErrorKind.CONFLICT,
)

/** The counter-proposal was answered after its deadline (RN-19). */
class CounterProposalExpired : BusinessRuleViolation(
    code = "counter_proposal_expired",
    message = "La contrapropuesta venció.",
    kind = BusinessErrorKind.CONFLICT,
)

/** The request does not exist. */
class MakeupRequestNotFound : BusinessRuleViolation(
    code = "not_found",
    message = "No existe esa solicitud de recuperación.",
    kind = BusinessErrorKind.NOT_FOUND,
)

/** The request is not in a state that allows the operation. */
class MakeupRequestStatusConflict(message: String) : BusinessRuleViolation(
    code = "status_conflict",
    message = message,
    kind = BusinessErrorKind.CONFLICT,
)

/** The request belongs to another student (DI-144). */
class RequestNotOwned : BusinessRuleViolation(
    code = "request_not_owned",
    message = "Esa solicitud no es tuya.",
    kind = BusinessErrorKind.FORBIDDEN,
)

/** The rejection reason is missing or too long (DI-153). */
class InvalidRejectionReason : BusinessRuleViolation(
    code = "validation_error",
    message = "El motivo del rechazo es obligatorio y tiene hasta $MAX_REJECTION_REASON_LENGTH caracteres.",
    kind = BusinessErrorKind.INVALID,
)
