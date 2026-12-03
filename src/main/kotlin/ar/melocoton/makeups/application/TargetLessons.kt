package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.makeups.domain.TargetLesson
import ar.melocoton.makeups.domain.lessonDates
import ar.melocoton.slots.domain.Slot
import java.time.LocalDate

/** Every lesson of the active [slots] from [from] to [to] inclusive, with its current occupancy. */
internal fun BookingRepository.targetLessonsBetween(slots: List<Slot>, from: LocalDate, to: LocalDate): List<TargetLesson> {
    val occupancy = occupancyInRange(slots.map { it.id }, from, to)
    return slots.flatMap { slot ->
        lessonDates(slot.dayOfWeek, from, to).map { date ->
            TargetLesson(
                slot.id, slot.dayOfWeek, slot.active, date, slot.startTime, slot.endTime,
                occupancy[LessonKey(slot.id, date)] ?: 0,
            )
        }
    }
}
