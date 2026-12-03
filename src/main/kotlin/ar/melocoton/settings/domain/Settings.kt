package ar.melocoton.settings.domain

/** The editable parameters of the workshop (CU-20). Only the ones a use case needs so far. */
data class Settings(
    /** How many days ahead a make-up can be requested; it also sets the end of the rolling window (DI-42). */
    val makeupHorizonDays: Int,
    /** Day of the month a monthly fee falls due (RN-12); 1..31, so a short month clamps it (DI-123). */
    val paymentDueDay: Int,
    /** How many months back an absence can still be recovered with a make-up (RN-14). */
    val absenceMaxAgeMonths: Int,
    /** Hours a counter-proposal waits for the student's answer before it expires (RN-19). */
    val counterProposalTtlHours: Int,
)
