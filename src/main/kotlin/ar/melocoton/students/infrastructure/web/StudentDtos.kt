package ar.melocoton.students.infrastructure.web

import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.shared.domain.PersonName
import ar.melocoton.shared.infrastructure.web.EMAIL_WITH_DOMAIN_DOT
import ar.melocoton.students.application.EnrollmentChange
import ar.melocoton.students.application.EnrollmentChangeImpact
import ar.melocoton.students.application.port.FixedSlotSummary
import ar.melocoton.students.application.port.StudentDirectoryEntry
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentSummary
import ar.melocoton.students.application.port.UpcomingLesson
import ar.melocoton.students.domain.EnrollmentType
import com.fasterxml.jackson.annotation.JsonAnySetter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Pattern
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

private const val TIME_EXAMPLE = "18:00"

/**
 * Body of POST /api/v1/students. Name, email, phone and enrollment type are required (DI-46). The text is
 * trimmed here; a blank or too long value is rejected by the domain with its own message.
 */
class CreateStudentRequest(
    name: String,
    email: String,
    phone: String,
    val enrollmentType: EnrollmentType,
    @field:Schema(
        type = "string",
        format = "date",
        example = "2026-11-02",
        description = "Only for MONTHLY, where it defaults to today; DROP_IN must not send it. " +
            "From the first day of the current month to one month after today (DI-58)",
    )
    val monthlyStartDate: LocalDate? = null,
) {
    @field:Schema(maxLength = PersonName.MAX_LENGTH)
    val name: String = name.trim()

    // Required, blank and length rules live in the domain (NewStudent), so POST and PATCH answer the same.
    // The format stays here. @Email alone accepts "a@b"; the shared pattern asks for a dot in the domain,
    // as for assistant teachers. A blank value passes both on purpose: the domain rejects it as required.
    @field:Email
    @field:Pattern(regexp = "|$EMAIL_WITH_DOMAIN_DOT")
    val email: String = email.trim()

    val phone: String = phone.trim()
}

/**
 * Body of PATCH /api/v1/students/{id}: name and phone, at least one (DI-46). Any other field, the email
 * included, is rejected with 400 instead of being ignored.
 */
class UpdateStudentRequest(
    @field:Schema(maxLength = PersonName.MAX_LENGTH)
    val name: String? = null,
    val phone: String? = null,
) {
    /** Jackson calls this for every JSON field the class does not declare; failing here makes it a 400. */
    @JsonAnySetter
    @Schema(hidden = true)
    fun rejectUnknownField(field: String, value: Any?) {
        throw IllegalArgumentException("Field '$field' cannot be edited here")
    }
}

/** Body of POST /api/v1/students/{id}/reactivate and of POST .../change-enrollment-type: the enrollment type to take. */
class EnrollmentTypeRequest(val enrollmentType: EnrollmentType)

/** A student's fixed slot. */
data class FixedSlotResponse(
    val id: Long,
    @field:Schema(description = "ISO day of the week: 1 is Monday, 7 is Sunday")
    val dayOfWeek: Int,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val endTime: LocalTime,
)

/** A row of the students list. */
data class StudentItemResponse(
    val id: Long,
    val name: String,
    val enrollmentType: EnrollmentType,
    val fixedSlot: FixedSlotResponse?,
    val active: Boolean,
    @field:Schema(type = "string", format = "date", description = "The 1st of the month the student leaves, when the withdrawal is scheduled (DI-187); the student attends until the day before. Null otherwise")
    val withdrawalEffectiveDate: LocalDate?,
)

/** A row of the students directory: only what the assistant teacher may read (RF-62). */
data class StudentDirectoryEntryResponse(
    val id: Long,
    val name: String,
    val phone: String,
    val active: Boolean,
)

/** The student after an enrollment change, and what it cancelled. */
data class EnrollmentChangeResponse(
    val student: StudentProfileResponse,
    val cancelled: CancelledResponse,
    @field:Schema(description = "1 when the student's pending withdrawal request was closed (DI-190), 0 otherwise")
    val closedWithdrawalRequests: Int,
)

/** What an enrollment change would do. The lists that do not apply to the direction are empty. */
data class EnrollmentChangeImpactResponse(
    val studentId: Long,
    val name: String,
    val from: EnrollmentType,
    val to: EnrollmentType,
    val fixedSlot: FixedSlotResponse?,
    val fixedBookings: List<UpcomingLessonResponse>,
    val makeupBookings: List<UpcomingLessonResponse>,
    val openMakeupRequest: OpenMakeupRequestResponse?,
    @field:Schema(description = "True when a change to DROP_IN would close the student's pending withdrawal request (DI-190)")
    val pendingWithdrawalRequest: Boolean,
    @field:Schema(description = "Future drop-in bookings a change to MONTHLY cancels; the payment stays (DI-136)")
    val dropInBookings: List<DropInBookingImpactResponse>,
)

data class DropInBookingImpactResponse(val lesson: UpcomingLessonResponse, val prepaid: Boolean)

/** A student's profile data. */
data class StudentProfileResponse(
    val id: Long,
    val name: String,
    val email: String,
    val phone: String,
    val active: Boolean,
    val enrollmentType: EnrollmentType,
    @field:Schema(type = "string", format = "date", description = "Only for MONTHLY students")
    val monthlyStartDate: LocalDate?,
    val fixedSlot: FixedSlotResponse?,
    @field:Schema(type = "string", format = "date", description = "The 1st of the month the student leaves, when the withdrawal is scheduled (DI-187); the student attends until the day before. Null otherwise")
    val withdrawalEffectiveDate: LocalDate?,
    @field:Schema(description = "Scheduled classes that have not started, by date and start time")
    val upcomingLessons: List<UpcomingLessonResponse>,
    @field:Schema(description = "Al día or Adeuda (RN-12). Null only when the student has no monthly span at all, current or closed (DI-111, DI-174)")
    val paymentStanding: PaymentStanding?,
    @field:ArraySchema(schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$", example = "2026-10"), arraySchema = Schema(description = "Months owed, oldest first; empty when up to date or without standing"))
    val owedMonths: List<YearMonth>,
)

/** A scheduled class of the student: a booking with its slot's day and time. */
data class UpcomingLessonResponse(
    val bookingId: Long,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
    val slotId: Long,
    @field:Schema(description = "ISO day of the week: 1 is Monday, 7 is Sunday")
    val dayOfWeek: Int,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val endTime: LocalTime,
    val type: BookingType,
)

fun UpcomingLesson.toResponse() = UpcomingLessonResponse(
    bookingId = bookingId,
    lessonDate = lessonDate,
    slotId = slotId,
    dayOfWeek = dayOfWeek.value,
    startTime = startTime,
    endTime = endTime,
    type = type,
)

fun FixedSlotSummary.toResponse() =
    FixedSlotResponse(id = id, dayOfWeek = dayOfWeek.value, startTime = startTime, endTime = endTime)

fun StudentSummary.toResponse() = StudentItemResponse(
    id = id,
    name = name,
    enrollmentType = enrollmentType,
    fixedSlot = fixedSlot?.toResponse(),
    active = active,
    withdrawalEffectiveDate = withdrawalEffectiveDate,
)

fun StudentDirectoryEntry.toResponse() =
    StudentDirectoryEntryResponse(id = id, name = name, phone = phone, active = active)

fun StudentProfile.toResponse() = StudentProfileResponse(
    id = id,
    name = name,
    email = email,
    phone = phone,
    active = active,
    enrollmentType = enrollmentType,
    monthlyStartDate = monthlyStartDate,
    fixedSlot = fixedSlot?.toResponse(),
    withdrawalEffectiveDate = withdrawalEffectiveDate,
    upcomingLessons = upcomingLessons.map { it.toResponse() },
    paymentStanding = monthlyStanding?.standing,
    owedMonths = monthlyStanding?.owedMonths.orEmpty(),
)

fun EnrollmentChange.toResponse() = EnrollmentChangeResponse(student.toResponse(), cancelled.toResponse(closedMakeupRequests), closedWithdrawalRequests)

fun EnrollmentChangeImpact.toResponse() = EnrollmentChangeImpactResponse(
    studentId = studentId,
    name = name,
    from = from,
    to = to,
    fixedSlot = fixedSlot?.toResponse(),
    fixedBookings = fixedBookings.map { it.toResponse() },
    makeupBookings = makeupBookings.map { it.toResponse() },
    openMakeupRequest = openMakeupRequest?.toResponse(),
    pendingWithdrawalRequest = pendingWithdrawalRequest,
    dropInBookings = dropInBookings.map { DropInBookingImpactResponse(it.lesson.toResponse(), it.prepaid) },
)
