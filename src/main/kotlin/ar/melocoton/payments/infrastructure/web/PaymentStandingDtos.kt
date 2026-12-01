package ar.melocoton.payments.infrastructure.web

import ar.melocoton.payments.application.StudentStanding
import ar.melocoton.payments.domain.PaymentStanding
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.YearMonth

/** A monthly student with their standing: Al día or Adeuda with the months owed, oldest first (RN-12). */
data class PaymentStandingResponse(
    val student: PaymentPersonResponse,
    val standing: PaymentStanding,
    @field:ArraySchema(schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-10"), arraySchema = Schema(description = "Empty when up to date"))
    val owedMonths: List<YearMonth>,
)

fun StudentStanding.toResponse() = PaymentStandingResponse(
    student = PaymentPersonResponse(studentId, name),
    standing = standing.standing,
    owedMonths = standing.owedMonths,
)
