package ar.melocoton.students.infrastructure.web

import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.pieces.domain.PieceStatus
import ar.melocoton.students.application.StudentHome
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.domain.EnrollmentType
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.YearMonth

/** The student's home (CU-21, RF-55, DI-203). */
data class StudentHomeResponse(
    @field:Schema(description = "Null when the student has no scheduled lesson ahead (CU-21 2a). A closed lesson is never given (DI-199)")
    val nextLesson: UpcomingLessonResponse?,
    @field:Schema(description = "Always the four statuses, in lifecycle order, with 0 where there are none; voided pieces are not counted (DI-222)")
    val pieceCounts: List<PieceCountResponse>,
    @field:Schema(description = "Al día or Adeuda (RN-12). Null only when the student has no monthly span at all, current or closed (DI-111, DI-174)")
    val paymentStanding: PaymentStanding?,
    @field:ArraySchema(schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-10"), arraySchema = Schema(description = "Months owed, oldest first; empty when up to date or without standing"))
    val owedMonths: List<YearMonth>,
)

data class PieceCountResponse(val status: PieceStatus, val count: Int)

/** The student's own data, only the catalog fields (D-33, DI-223). */
data class MyProfileResponse(
    val name: String,
    val email: String,
    val phone: String,
    val enrollmentType: EnrollmentType,
    val fixedSlot: FixedSlotResponse?,
)

fun StudentHome.toResponse() = StudentHomeResponse(
    nextLesson = nextLesson?.toResponse(),
    pieceCounts = PieceStatus.entries.map { PieceCountResponse(it, pieceCounts[it] ?: 0) },
    paymentStanding = monthlyStanding?.standing,
    owedMonths = monthlyStanding?.owedMonths.orEmpty(),
)

fun StudentProfile.toMyProfileResponse() = MyProfileResponse(
    name = name,
    email = email,
    phone = phone,
    enrollmentType = enrollmentType,
    fixedSlot = fixedSlot?.toResponse(),
)
