package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.LessonClosureQueries
import ar.melocoton.bookings.application.port.LessonClosureImpactRows
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.RollingWindow
import ar.melocoton.bookings.domain.requireClosable
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/** The lesson to close, with the bookings, requests and drop-in students that closing it reaches. */
class LessonClosureImpact(val slot: Slot, val lessonDate: LocalDate, val rows: LessonClosureImpactRows)

/**
 * CU-19 2, RF-51: the lead teacher previews closing a lesson, with the drop-in students to warn. It is a preview:
 * what [CloseLesson] cancels is decided again under its locks. It fails for the same reasons closing does, so a
 * lesson that cannot be closed has no preview.
 */
@Service
class GetLessonClosureImpact(
    private val slots: SlotRepository,
    private val closures: LessonClosureRepository,
    private val queries: LessonClosureQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun get(slotId: Long, lessonDate: LocalDate): LessonClosureImpact {
        val now = WorkshopTime.now(clock)
        val slot = slots.findById(slotId) ?: throw SlotNotFound()
        val windowEnd = RollingWindow.endDate(now.toLocalDate(), settings.get().makeupHorizonDays)
        requireClosable(
            slotActive = slot.active,
            slotDay = slot.dayOfWeek,
            slotStartTime = slot.startTime,
            lessonDate = lessonDate,
            alreadyClosed = closures.exists(slotId, lessonDate),
            windowEnd = windowEnd,
            now = now,
        )
        return LessonClosureImpact(slot, lessonDate, queries.findImpact(slotId, lessonDate, clock.instant()))
    }
}
