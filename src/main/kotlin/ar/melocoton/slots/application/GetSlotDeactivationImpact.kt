package ar.melocoton.slots.application

import ar.melocoton.bookings.domain.firstUnstartedLessonDate
import ar.melocoton.slots.application.port.SlotDeactivationQueries
import ar.melocoton.slots.application.port.SlotDeactivationRows
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** What deactivating a slot reaches: the slot and the students, lessons and requests that come with it. */
class SlotDeactivationImpact(val slot: Slot, val rows: SlotDeactivationRows)

/**
 * CU-03 E2, RF-06, RN-17 4c: the lead teacher previews a slot deactivation, with the students to warn. A slot that is
 * already inactive has an impact only while its deactivation is unfinished (DI-179).
 */
@Service
class GetSlotDeactivationImpact(
    private val slots: SlotRepository,
    private val queries: SlotDeactivationQueries,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun get(slotId: Long): SlotDeactivationImpact {
        val slot = slots.findById(slotId) ?: throw SlotNotFound()
        val rows = queries.findImpact(slotId, firstUnstartedLessonDate(slot.startTime, clock.workshopNow()))
        slot.requireDeactivationPending { rows.hasLeftovers }
        return SlotDeactivationImpact(slot, rows)
    }
}
