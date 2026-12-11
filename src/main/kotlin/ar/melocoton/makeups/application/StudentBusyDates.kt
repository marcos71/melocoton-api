package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.projectedFixedLessonDates
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.domain.Student
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * RN-18, DI-165: the days a make-up cannot use: an active booking now, or a fixed booking still to be generated.
 * It takes no locks: the caller holds the ones it needs.
 */
@Component
class StudentBusyDates(
    private val bookings: BookingRepository,
    private val slots: SlotRepository,
    private val closures: LessonClosureRepository,
) {

    fun between(student: Student, from: LocalDate, to: LocalDate, now: LocalDateTime): Set<LocalDate> {
        val active = bookings.activeLessonDates(student.userId, from, to)
        if (!student.hasFixedSlotToFill) return active
        val slot = checkNotNull(slots.findById(checkNotNull(student.fixedSlotId))) {
            "Fixed slot ${student.fixedSlotId} of student ${student.userId} disappeared"
        }
        // The window job only extends active fixed slots, so an inactive one will not get new bookings.
        if (!slot.active) return active
        val existing = bookings.existingStudentBookings(student.userId, slot.id, now.toLocalDate(), to)
        val closedDates = closures.findClosedDates(slot.id, now.toLocalDate(), to)
        return active + projectedFixedLessonDates(
            slot.dayOfWeek, slot.startTime, checkNotNull(student.monthlyStartDate), now, from, to, existing, closedDates,
        )
    }
}
