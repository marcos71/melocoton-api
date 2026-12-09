package ar.melocoton.slots.infrastructure.web

import ar.melocoton.slots.application.SlotDeactivation
import ar.melocoton.slots.application.SlotDeactivationImpact
import ar.melocoton.slots.application.SlotOverview
import ar.melocoton.slots.application.port.AffectedFixedStudent
import ar.melocoton.slots.application.port.AffectedLesson
import ar.melocoton.slots.application.port.AffectedStudent
import ar.melocoton.slots.domain.LessonOccupancy
import ar.melocoton.slots.domain.Slot
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.time.LocalTime

private const val TIME_EXAMPLE = "18:00"

/**
 * Body of POST /api/v1/slots. Every field is required (CU-03). The domain checks the ranges, so a day out
 * of 1 to 7 or a start that is not before the end are 400 validation_error. There is no capacity: every slot holds 12 (DI-64).
 */
class CreateSlotRequest(
    @field:Schema(description = "ISO day of the week: 1 is Monday, 7 is Sunday", minimum = "1", maximum = "7")
    val dayOfWeek: Int,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val endTime: LocalTime,
)

/** Body of PATCH /api/v1/slots/{id}. At least one field; day and time only while the slot has no bookings (DI-45). */
class UpdateSlotRequest(
    @field:Schema(description = "ISO day of the week: 1 is Monday, 7 is Sunday", minimum = "1", maximum = "7")
    val dayOfWeek: Int? = null,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime? = null,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val endTime: LocalTime? = null,
)

/** A slot: a weekly time range with its capacity, the same for every slot (DI-64). */
data class SlotResponse(
    val id: Long,
    @field:Schema(description = "ISO day of the week: 1 is Monday, 7 is Sunday")
    val dayOfWeek: Int,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val endTime: LocalTime,
    val capacity: Int,
    val active: Boolean,
)

/** A slot with its future lessons that have more occupied places than the capacity (DI-43). */
data class SlotItemResponse(
    val id: Long,
    @field:Schema(description = "ISO day of the week: 1 is Monday, 7 is Sunday")
    val dayOfWeek: Int,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = TIME_EXAMPLE, description = "HH:mm")
    val endTime: LocalTime,
    val capacity: Int,
    val active: Boolean,
    @field:Schema(description = "Lessons not started yet whose occupancy is above the capacity, by date")
    val upcomingOverbookedLessons: List<OverbookedLessonResponse>,
    @field:Schema(
        description = "Whether day and time can still be changed: the slot is active and never had a booking (DI-45, DI-63)",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val scheduleEditable: Boolean,
    @field:Schema(
        description = "Active students whose fixed slot is this one; never above the capacity when assigned (DI-66)",
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val fixedStudents: Int,
)

/** A lesson over capacity: its date and how many places are occupied. */
data class OverbookedLessonResponse(val lessonDate: LocalDate, val occupancy: Int)

fun Slot.toResponse() = SlotResponse(
    id = id,
    dayOfWeek = dayOfWeek.value,
    startTime = startTime,
    endTime = endTime,
    capacity = Slot.CAPACITY,
    active = active,
)

fun LessonOccupancy.toResponse() = OverbookedLessonResponse(lessonDate = lessonDate, occupancy = occupancy)

fun SlotOverview.toResponse() = SlotItemResponse(
    id = slot.id,
    dayOfWeek = slot.dayOfWeek.value,
    startTime = slot.startTime,
    endTime = slot.endTime,
    capacity = Slot.CAPACITY,
    active = slot.active,
    upcomingOverbookedLessons = overbookedLessons.map { it.toResponse() },
    scheduleEditable = scheduleEditable,
    fixedStudents = fixedStudents,
)

/** A student a deactivation reaches, with the phone to warn them (RN-17 4c). */
data class AffectedStudentResponse(val id: Long, val name: String, val phone: String)

/** A fixed student of the slot and the date their scheduled withdrawal takes effect, if any (DI-187, DI-191), and whether they have a pending withdrawal request (DI-190, DI-194). */
data class AffectedFixedStudentResponse(
    val id: Long,
    val name: String,
    val phone: String,
    @field:Schema(type = "string", format = "date", description = "The 1st of the month the student's scheduled withdrawal takes effect (DI-187); deactivating the slot applies it now (DI-191). Null when none is scheduled")
    val withdrawalEffectiveDate: LocalDate?,
    @field:Schema(description = "Whether the student has a pending withdrawal request; deactivating the slot closes it (DI-190, DI-194)")
    val pendingWithdrawalRequest: Boolean,
)

/** A student and the lesson date they lose. */
data class AffectedLessonResponse(
    val student: AffectedStudentResponse,
    @field:Schema(type = "string", format = "date")
    val lessonDate: LocalDate,
)

/** What deactivating a slot reaches (CU-03 E2, RF-06, DI-180). */
data class SlotDeactivationImpactResponse(
    val slot: SlotResponse,
    @field:Schema(description = "Students whose fixed slot is this one: they stay monthly without a fixed slot, except those with a scheduled withdrawal, who leave now (DI-191)")
    val fixedStudents: List<AffectedFixedStudentResponse>,
    @field:Schema(description = "Scheduled fixed bookings of lessons that have not started")
    val fixedBookings: Int,
    val makeupBookings: List<AffectedLessonResponse>,
    @field:Schema(description = "Drop-in bookings are cancelled too; the payment is untouched (DI-180)")
    val dropInBookings: List<AffectedLessonResponse>,
    @field:Schema(description = "Open make-up requests whose lesson would be in this slot")
    val openRequests: List<AffectedLessonResponse>,
)

/** What the deactivation released and cancelled. */
data class SlotDeactivationResponse(
    val slot: SlotResponse,
    val releasedStudents: Int,
    val fixedBookings: Int,
    val dropInBookings: Int,
    val makeupBookings: Int,
    val makeupRequests: Int,
    @field:Schema(description = "Pending withdrawal requests of the released students that were closed (DI-190)")
    val closedWithdrawalRequests: Int,
)

private fun AffectedStudent.toResponse() = AffectedStudentResponse(id, name, phone)

private fun AffectedFixedStudent.toResponse() = AffectedFixedStudentResponse(
    student.id, student.name, student.phone, withdrawalEffectiveDate, pendingWithdrawalRequest,
)

private fun AffectedLesson.toResponse() = AffectedLessonResponse(student.toResponse(), lessonDate)

fun SlotDeactivationImpact.toResponse() = SlotDeactivationImpactResponse(
    slot = slot.toResponse(),
    fixedStudents = rows.fixedStudents.map { it.toResponse() },
    fixedBookings = rows.fixedBookingCount,
    makeupBookings = rows.makeupBookings.map { it.toResponse() },
    dropInBookings = rows.dropInBookings.map { it.toResponse() },
    openRequests = rows.openRequests.map { it.toResponse() },
)

fun SlotDeactivation.toResponse() = SlotDeactivationResponse(
    slot = slot.toResponse(),
    releasedStudents = releasedStudents,
    fixedBookings = fixedBookings,
    dropInBookings = dropInBookings,
    makeupBookings = makeupBookings,
    makeupRequests = makeupRequests,
    closedWithdrawalRequests = closedWithdrawalRequests,
)
