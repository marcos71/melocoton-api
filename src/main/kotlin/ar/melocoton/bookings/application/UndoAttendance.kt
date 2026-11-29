package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingNotFound
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * DI-49, DI-99, CU-18 3b: a teacher returns a marked booking to scheduled, on the day of the lesson.
 * It takes no actor because the undo stores nobody: the recorder is cleared.
 *
 * Lock order: the slot, then the booking, as in [RecordAttendance]; undoing an Ausente takes a place back.
 */
@Service
class UndoAttendance(
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val clock: Clock,
) {
    @Transactional
    fun undo(bookingId: Long): Booking {
        val now = WorkshopTime.now(clock)

        val slotId = bookings.findSlotId(bookingId) ?: throw BookingNotFound()
        checkNotNull(slots.lockById(slotId)) { "Slot $slotId of booking $bookingId disappeared" }
        val booking = bookings.lockById(bookingId) ?: throw BookingNotFound()

        val changed = booking.undoAttendance(bookings.occupancyOn(slotId, booking.lessonDate), Slot.CAPACITY, now)
        if (changed) bookings.save(booking)
        return booking
    }
}
