package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingNotFound
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * CU-18 3 to 6 and 3a to 3c, RF-49 (without the make-up consequences, which arrive in iteration 6), CP-12:
 * a teacher marks or corrects the attendance of a booking on the day of the lesson.
 *
 * Lock order: the slot, then the booking. The slot lock (D-43) is needed because correcting a drop-in
 * from Ausente to Presente takes a place. Iteration 6 will lock the student first, and it must stay
 * first in the order (DI-55).
 */
@Service
class RecordAttendance(
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val clock: Clock,
) {
    @Transactional
    fun record(bookingId: Long, mark: AttendanceMark, actorId: Long): Booking {
        val instant = clock.instant()
        val now = WorkshopTime.now(clock)

        val slotId = bookings.findSlotId(bookingId) ?: throw BookingNotFound()
        val slot = checkNotNull(slots.lockById(slotId)) { "Slot $slotId of booking $bookingId disappeared" }
        val booking = bookings.lockById(bookingId) ?: throw BookingNotFound()

        val changed = booking.recordAttendance(
            mark = mark,
            slotStartTime = slot.startTime,
            occupancy = bookings.occupancyOn(slotId, booking.lessonDate),
            capacity = Slot.CAPACITY,
            recordedBy = actorId,
            now = now,
            recordedAt = instant,
        )
        if (changed) bookings.save(booking)
        return booking
    }
}
