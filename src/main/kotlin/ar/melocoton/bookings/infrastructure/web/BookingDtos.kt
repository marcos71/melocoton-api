package ar.melocoton.bookings.infrastructure.web

import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.Booking

/** Body of POST /api/v1/bookings/{id}/record-attendance (CU-18) and of .../late-attendance (DI-106). */
class RecordAttendanceRequest(val status: AttendanceMark)

/** The booking after its attendance changed. Iteration 6 adds the original booking of a make-up. */
data class AttendanceResponse(val booking: BookingResponse)

fun Booking.toAttendanceResponse() = AttendanceResponse(toResponse())
