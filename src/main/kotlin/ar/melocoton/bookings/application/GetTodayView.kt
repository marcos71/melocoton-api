package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.TodayBooking
import ar.melocoton.bookings.application.port.TodayBookingRow
import ar.melocoton.bookings.application.port.TodayLesson
import ar.melocoton.bookings.application.port.TodayPiece
import ar.melocoton.bookings.application.port.TodayPieceRow
import ar.melocoton.bookings.application.port.TodayQueries
import ar.melocoton.bookings.application.port.TodayStudent
import ar.melocoton.bookings.application.port.TodayView
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.SlotSchedule
import ar.melocoton.bookings.domain.allowedAttendanceMarks
import ar.melocoton.bookings.domain.attendanceUndoAllowed
import ar.melocoton.bookings.domain.effectiveStatus
import ar.melocoton.bookings.domain.lessonOf
import ar.melocoton.bookings.domain.lessonPhase
import ar.melocoton.bookings.domain.nextLessonAfter
import ar.melocoton.bookings.domain.occupancyOf
import ar.melocoton.bookings.domain.prepaymentStatusOf
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotStatusFilter
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDateTime

/**
 * CU-05 steps 1-4 and 2a-2b: today's lessons with their bookings, the students' active pieces and,
 * when there is no lesson today, the next one (RF-41, RF-42, RF-43). Every active slot of today's weekday
 * is listed, even without bookings (DI-102). Booking statuses are the effective ones (RN-21), so the view
 * is right after 23:59 even if the close-attendance job has not run. Lesson closures come with iteration 7.
 * Read only: each query is one round trip for all the lessons.
 */
@Service
class GetTodayView(
    private val slots: SlotRepository,
    private val queries: TodayQueries,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun view(): TodayView {
        val now = WorkshopTime.now(clock)
        val today = now.toLocalDate()
        val activeSlots = slots.findAll(SlotStatusFilter.ACTIVE)
        val slotsToday = activeSlots
            .filter { it.dayOfWeek == today.dayOfWeek }
            .sortedWith(compareBy({ it.startTime }, { it.id }))

        val bookingsBySlot = queries.findBookings(slotsToday.map { it.id }, today).groupBy { it.slotId }
        val studentIds = bookingsBySlot.values.flatten().map { it.studentId }.distinct()
        val piecesByStudent = queries.findActivePieces(studentIds).groupBy { it.studentId }

        val lessons = slotsToday.map { toLesson(it, bookingsBySlot[it.id].orEmpty(), piecesByStudent, now) }
        val nextLesson = if (lessons.isEmpty()) nextLessonAfter(activeSlots.map { it.toSchedule() }, today) else null
        return TodayView(today, lessons, nextLesson)
    }

    private fun toLesson(
        slot: Slot,
        rows: List<TodayBookingRow>,
        piecesByStudent: Map<Long, List<TodayPieceRow>>,
        now: LocalDateTime,
    ): TodayLesson {
        val bookings = rows.map { it.toBooking(slot, piecesByStudent[it.studentId].orEmpty(), now) }
        val lesson = lessonOf(
            slot.id, slot.dayOfWeek, slot.startTime, slot.endTime, Slot.CAPACITY, now.toLocalDate(),
            occupancyOf(bookings.map { it.status }), now,
        )
        return TodayLesson(
            slotId = slot.id,
            startTime = slot.startTime,
            endTime = slot.endTime,
            phase = lessonPhase(lesson.lessonDate, slot.startTime, slot.endTime, now),
            capacity = lesson.capacity,
            occupancy = lesson.occupancy,
            overbooked = lesson.overbooked,
            expectedCount = bookings.size,
            pendingAttendanceCount = bookings.count { it.status == BookingStatus.SCHEDULED },
            bookings = bookings,
        )
    }

    private fun TodayBookingRow.toBooking(slot: Slot, pieces: List<TodayPieceRow>, now: LocalDateTime): TodayBooking {
        val effective = effectiveStatus(status, lessonDate, now)
        return TodayBooking(
            id = id,
            type = type,
            status = effective,
            allowedMarks = allowedAttendanceMarks(type, effective, lessonDate, slot.startTime, now),
            undoAllowed = attendanceUndoAllowed(type, effective, lessonDate, now),
            student = TodayStudent(studentId, studentName, studentPhone),
            prepaymentStatus = prepaymentStatusOf(type, prepaid),
            pieces = pieces.map { it.toPiece() },
        )
    }

    private fun TodayPieceRow.toPiece() = TodayPiece(id, name, status, status.pendingAction, status.next())

    private fun Slot.toSchedule() = SlotSchedule(id, dayOfWeek, startTime, endTime)
}
