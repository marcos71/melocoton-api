package ar.melocoton.payments.domain

import ar.melocoton.shared.domain.BusinessErrorKind
import ar.melocoton.shared.domain.BusinessRuleViolation
import ar.melocoton.shared.domain.InArrearsDetails
import ar.melocoton.shared.domain.inSpanish
import java.time.LocalDate
import java.time.YearMonth

/** The payment data is not valid: a missing or wrong field, or a date in the future (CU-16 3b, DI-117). */
class InvalidPayment(message: String) : BusinessRuleViolation(
    code = "validation_error",
    message = message,
    kind = BusinessErrorKind.INVALID,
)

/** The month is after the current one (D-49, CP-18). */
class FuturePeriod : BusinessRuleViolation(
    code = "future_period",
    message = "No se pueden registrar pagos de meses futuros.",
    kind = BusinessErrorKind.INVALID,
)

/** The student was not a monthly student in that month, so there is no fee to pay (DI-119). */
class PeriodNotPayable : BusinessRuleViolation(
    code = "period_not_payable",
    message = "Ese mes no se puede pagar: el alumno no era mensual en ese mes.",
    kind = BusinessErrorKind.INVALID,
)

/** The booking is not a drop-in class of the student, or it is cancelled (DI-118). */
class BookingNotPayable : BusinessRuleViolation(
    code = "booking_not_payable",
    message = "Esa reserva no es una clase suelta del alumno que se pueda pagar.",
    kind = BusinessErrorKind.INVALID,
)

/** An inactive student cannot be charged (DI-112). Same code as the students module, by design. */
class InactivePayer : BusinessRuleViolation(
    code = "student_inactive",
    message = "El alumno está inactivo: no se le pueden registrar pagos.",
    kind = BusinessErrorKind.CONFLICT,
)

/**
 * The student owes months from a closed monthly span, a withdrawal or a change to drop-in (DI-110, DI-175):
 * until those payments are registered, no fixed slot is assigned and no drop-in class is booked.
 * Same code as the make-up block, with the same details (DI-23).
 */
class DebtFromClosedSpans(owedMonths: List<YearMonth>) : BusinessRuleViolation(
    code = "in_arrears",
    message = "El alumno adeuda ${owedMonths.joinToString(", ") { it.inSpanish() }} de cuando era mensual: " +
        "hasta registrar esos pagos no se le asigna turno fijo ni reserva clases sueltas.",
    kind = BusinessErrorKind.CONFLICT,
    details = InArrearsDetails(owedMonths),
)

/** There is already a payment for the same month or class; it needs confirmation (CU-16 3a). */
class PossibleDuplicate(existing: Payment) : BusinessRuleViolation(
    code = POSSIBLE_DUPLICATE_CODE,
    message = possibleDuplicateMessage(existing.concept),
    kind = BusinessErrorKind.CONFLICT,
    details = PossibleDuplicateDetails.of(existing),
)

/** `details` of `possible_duplicate` (DI-114): the payment that is already there. */
data class PossibleDuplicateDetails(val existingPayment: ExistingPayment) {
    companion object {
        fun of(existing: Payment) = PossibleDuplicateDetails(
            ExistingPayment(existing.id, existing.paidOn, existing.amount, existing.method),
        )
    }
}

data class ExistingPayment(val id: Long, val paidOn: LocalDate, val amount: Int, val method: PaymentMethod)

internal const val POSSIBLE_DUPLICATE_CODE = "possible_duplicate"

internal fun possibleDuplicateMessage(concept: PaymentConcept): String = when (concept) {
    PaymentConcept.MONTHLY_FEE -> "Ya hay un pago registrado de ese mes. Confirmá si querés registrar otro."
    PaymentConcept.DROP_IN_CLASS -> "Ya hay un pago registrado de esa clase. Confirmá si querés registrar otro."
}
