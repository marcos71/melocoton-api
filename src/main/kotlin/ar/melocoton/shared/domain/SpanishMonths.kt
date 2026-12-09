package ar.melocoton.shared.domain

import java.time.Month
import java.time.YearMonth

private val SPANISH_MONTHS = mapOf(
    Month.JANUARY to "enero", Month.FEBRUARY to "febrero", Month.MARCH to "marzo", Month.APRIL to "abril",
    Month.MAY to "mayo", Month.JUNE to "junio", Month.JULY to "julio", Month.AUGUST to "agosto",
    Month.SEPTEMBER to "septiembre", Month.OCTOBER to "octubre", Month.NOVEMBER to "noviembre",
    Month.DECEMBER to "diciembre",
)

/** The month and year for the messages people read (DI-20), like "septiembre 2026". */
fun YearMonth.inSpanish(): String = "${SPANISH_MONTHS.getValue(month)} $year"
