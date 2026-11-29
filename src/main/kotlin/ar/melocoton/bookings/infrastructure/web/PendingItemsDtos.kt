package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.application.port.PendingItems
import ar.melocoton.bookings.application.port.UnrecordedBookingRow
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.time.LocalTime

/**
 * The Pendientes screen (DI-94). Each group is a named property: later groups (makeup and withdrawal
 * requests, lead teacher only) are added as nullable properties omitted for the assistant teacher (DI-96).
 */
data class PendingItemsResponse(
    @field:Schema(description = "Sum of the counts of the groups present; the number of the Pendientes badge")
    val total: Int,
    val unrecordedBookings: UnrecordedBookingsGroup,
)

data class UnrecordedBookingsGroup(
    val count: Int,
    @field:Schema(description = "Lessons of the last 30 days without attendance, newest first (DI-95)")
    val items: List<UnrecordedBookingItem>,
)

data class UnrecordedBookingItem(
    val bookingId: Long,
    @field:Schema(type = "string", format = "date", example = "2026-11-18")
    val lessonDate: LocalDate,
    val slotId: Long,
    @field:Schema(type = "string", example = "18:00", description = "HH:mm")
    val startTime: LocalTime,
    @field:Schema(type = "string", example = "20:00", description = "HH:mm")
    val endTime: LocalTime,
    val student: StudentContactResponse,
)

fun PendingItems.toResponse() = PendingItemsResponse(
    total = total,
    unrecordedBookings = UnrecordedBookingsGroup(unrecordedBookings.size, unrecordedBookings.map { it.toItem() }),
)

private fun UnrecordedBookingRow.toItem() = UnrecordedBookingItem(
    bookingId = bookingId,
    lessonDate = lessonDate,
    slotId = slotId,
    startTime = startTime,
    endTime = endTime,
    student = StudentContactResponse(studentId, studentName, studentPhone),
)
