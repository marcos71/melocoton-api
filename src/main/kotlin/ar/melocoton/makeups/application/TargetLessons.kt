package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.makeups.domain.TargetLesson
import ar.melocoton.makeups.domain.lessonDates
import ar.melocoton.slots.domain.Slot
import java.time.LocalDate

/** Every lesson of the active [slots] from [from] to [to] inclusive, with its current occupancy and whether it is closed. */
internal fun targetLessonsBetween(
    bookings: BookingRepository,
    closures: LessonClosureRepository,
    slots: List<Slot>,
    from: LocalDate,
    to: LocalDate,
): List<TargetLesson> {
    val slotIds = slots.map { it.id }
    val occupancy = bookings.occupancyInRange(slotIds, from, to)
    val closed = closures.findClosedLessons(slotIds, from, to)
    return slots.flatMap { slot ->
        lessonDates(slot.dayOfWeek, from, to).map { date ->
            val key = LessonKey(slot.id, date)
            TargetLesson(
                slot.id, slot.dayOfWeek, slot.active, date, slot.startTime, slot.endTime, occupancy[key] ?: 0, closed = key in closed,
            )
        }
    }
}
