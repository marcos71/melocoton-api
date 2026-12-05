package ar.melocoton.shared.domain

import java.time.YearMonth

/** `details` of `in_arrears` (DI-23): the months the student owes, so the screen can show them. Shared by the makeups and payments domains. */
data class InArrearsDetails(val owedMonths: List<YearMonth>)
