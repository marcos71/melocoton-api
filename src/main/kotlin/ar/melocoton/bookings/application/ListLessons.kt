package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.Lesson
import ar.melocoton.bookings.domain.RollingWindow
import ar.melocoton.bookings.domain.lessonClosureViolation
import ar.melocoton.bookings.domain.lessonsOfSlot
import ar.melocoton.bookings.domain.requireValidLessonRange
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotNotFound
import ar.melocoton.slots.domain.SlotStatusFilter
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/** A lesson of the list and whether the teacher can close it now (DI-212). */
data class ListedLesson(val lesson: Lesson, val closable: Boolean)

/**
 * DI-56, CU-04 steps 3 and 3a: the lessons of the active slots (or of one) between two dates, with their
 * free capacity. Read only; the occupancy and the closures of the whole range are one grouped query each.
 * A lesson says whether it is closed (RF-51) and whether the teacher can still close it (CU-19).
 */
@Service
class ListLessons(
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val closures: LessonClosureRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(from: LocalDate, to: LocalDate, slotId: Long?): List<ListedLesson> {
        requireValidLessonRange(from, to)
        val now = WorkshopTime.now(clock)
        val windowEnd = RollingWindow.endDate(now.toLocalDate(), settings.get().makeupHorizonDays)
        val candidates = if (slotId != null) {
            listOfNotNull((slots.findById(slotId) ?: throw SlotNotFound()).takeIf { it.active })
        } else {
            slots.findAll(SlotStatusFilter.ACTIVE)
        }
        val candidateIds = candidates.map { it.id }
        val occupancy = bookings.occupancyInRange(candidateIds, from, to)
        val closed = closures.findClosedLessons(candidateIds, from, to)
        return candidates
            .flatMap { slot ->
                val ofSlot = occupancy.filterKeys { it.slotId == slot.id }.mapKeys { (key, _) -> key.lessonDate }
                val closedDates = closed.filter { it.slotId == slot.id }.map { it.lessonDate }.toSet()
                lessonsOfSlot(
                    slot.id, slot.dayOfWeek, slot.startTime, slot.endTime, Slot.CAPACITY, from, to, ofSlot, now, closedDates,
                ).map { lesson ->
                    val violation = lessonClosureViolation(
                        slotActive = slot.active,
                        slotDay = slot.dayOfWeek,
                        slotStartTime = slot.startTime,
                        lessonDate = lesson.lessonDate,
                        alreadyClosed = lesson.closed,
                        windowEnd = windowEnd,
                        now = now,
                    )
                    ListedLesson(lesson, closable = violation == null)
                }
            }
            .sortedWith(compareBy({ it.lesson.lessonDate }, { it.lesson.startTime }))
    }
}
