package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.application.port.TodayBooking
import ar.melocoton.bookings.application.port.TodayBookingRow
import ar.melocoton.bookings.application.port.TodayLesson
import ar.melocoton.bookings.application.port.TodayPiece
import ar.melocoton.bookings.application.port.TodayPieceRow
import ar.melocoton.bookings.application.port.TodayQueries
import ar.melocoton.bookings.application.port.TodayStudent
import ar.melocoton.bookings.application.port.TodayView
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.bookings.domain.SlotSchedule
import ar.melocoton.bookings.domain.allowedAttendanceMarks
import ar.melocoton.bookings.domain.effectiveStatus
import ar.melocoton.bookings.domain.lessonOf
import ar.melocoton.bookings.domain.lessonPhase
import ar.melocoton.bookings.domain.nextLessonAfter
import ar.melocoton.bookings.domain.occupancyOf
import ar.melocoton.bookings.domain.prepaymentStatusOf
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.PaymentStanding
import ar.melocoton.payments.domain.canSeePayments
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.Role
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotStatusFilter
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * CU-05 steps 1-4 and 2a-2b: today's lessons with their bookings, the students' active pieces and,
 * when there is no lesson today, the next one (RF-41, RF-42, RF-43). Every active slot of today's weekday
 * is listed, even without bookings (DI-102). Booking statuses are the effective ones (RN-21), so the view
 * is right after 23:59 even if the close-attendance job has not run. A closed lesson is listed and marked closed,
 * the next lesson skips it, and the next lesson is shown when no lesson is given today (RF-51, DI-102, DI-199, DI-233).
 * Read only: each query is one round trip for all the lessons.
 */
@Service
class GetTodayView(
    private val slots: SlotRepository,
    private val queries: TodayQueries,
    private val closures: LessonClosureRepository,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun view(viewer: Role): TodayView {
        val now = WorkshopTime.now(clock)
        val today = now.toLocalDate()
        val activeSlots = slots.findAll(SlotStatusFilter.ACTIVE)
        val closed = closures.findClosedLessons(activeSlots.map { it.id }, today, to = null)
        val slotsToday = activeSlots
            .filter { it.dayOfWeek == today.dayOfWeek }
            .sortedWith(compareBy({ it.startTime }, { it.id }))

        val bookingsBySlot = queries.findBookings(slotsToday.map { it.id }, today).groupBy { it.slotId }
        val studentIds = bookingsBySlot.values.flatten().map { it.studentId }.distinct()
        val piecesByStudent = queries.findActivePieces(studentIds).groupBy { it.studentId }

        val standings = standingsOf(viewer, studentIds, today)

        val closureReasons = closureReasonsOfToday(slotsToday, today, closed)
        val lessons = slotsToday.map {
            toLesson(
                it, bookingsBySlot[it.id].orEmpty(), piecesByStudent, standings, now,
                closed = LessonKey(it.id, today) in closed, closureReason = closureReasons[it.id],
            )
        }
        val nextLesson = if (lessons.all { it.closed }) nextLessonAfter(activeSlots.map { it.toSchedule() }, today, closed) else null
        return TodayView(today, lessons, nextLesson)
    }

    private fun toLesson(
        slot: Slot,
        rows: List<TodayBookingRow>,
        piecesByStudent: Map<Long, List<TodayPieceRow>>,
        standings: Map<Long, PaymentStanding>,
        now: LocalDateTime,
        closed: Boolean,
        closureReason: String?,
    ): TodayLesson {
        val bookings = rows.map { it.toBooking(slot, piecesByStudent[it.studentId].orEmpty(), standings[it.studentId], now) }
        val lesson = lessonOf(
            slot.id, slot.dayOfWeek, slot.startTime, slot.endTime, Slot.CAPACITY, now.toLocalDate(),
            occupancyOf(bookings.map { it.status }), now, closed = closed,
        )
        return TodayLesson(
            slotId = slot.id,
            startTime = slot.startTime,
            endTime = slot.endTime,
            phase = lessonPhase(lesson.lessonDate, slot.startTime, slot.endTime, now),
            capacity = lesson.capacity,
            occupancy = lesson.occupancy,
            overbooked = lesson.overbooked,
            closed = lesson.closed,
            closureReason = closureReason,
            expectedCount = bookings.size,
            pendingAttendanceCount = bookings.count { it.status == BookingStatus.SCHEDULED },
            bookings = bookings,
        )
    }

    /** The reason of each closed lesson of today by slot id, read in one query and only when something is closed (D-47, DI-233). */
    private fun closureReasonsOfToday(slotsToday: List<Slot>, today: LocalDate, closed: Set<LessonKey>): Map<Long, String> =
        closures.findByLessons(slotsToday.map { LessonKey(it.id, today) }.filter { it in closed })
            .mapKeys { it.key.slotId }
            .mapValues { it.value.reason }

    private fun TodayBookingRow.toBooking(
        slot: Slot,
        pieces: List<TodayPieceRow>,
        paymentStanding: PaymentStanding?,
        now: LocalDateTime,
    ): TodayBooking {
        val effective = effectiveStatus(status, lessonDate, now)
        return TodayBooking(
            id = id,
            type = type,
            status = effective,
            allowedMarks = allowedAttendanceMarks(type, effective, lessonDate, slot.startTime, now),
            student = TodayStudent(studentId, studentName, studentPhone),
            prepaymentStatus = prepaymentStatusOf(type, prepaid),
            paymentStanding = paymentStanding,
            pieces = pieces.map { it.toPiece() },
        )
    }

    /** Only whoever may see payments gets standings, read for every student of the day in one query (D-29, DI-93, DI-126). */
    private fun standingsOf(viewer: Role, studentIds: List<Long>, today: LocalDate): Map<Long, PaymentStanding> {
        if (!canSeePayments(viewer) || studentIds.isEmpty()) return emptyMap()
        val paymentDueDay = settings.get().paymentDueDay
        return payments.findMonthlyPayers(studentIds)
            .mapNotNull { payer -> payer.standing(paymentDueDay, today)?.let { payer.studentId to it.standing } }
            .toMap()
    }

    private fun TodayPieceRow.toPiece() = TodayPiece(id, name, status, status.pendingAction, status.next())

    private fun Slot.toSchedule() = SlotSchedule(id, dayOfWeek, startTime, endTime)
}
