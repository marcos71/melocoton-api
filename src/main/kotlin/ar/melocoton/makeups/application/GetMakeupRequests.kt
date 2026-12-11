package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.freeSpots
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.domain.MakeupRequestNotFound
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.makeups.domain.MakeupRequestStatusConflict
import ar.melocoton.makeups.domain.horizonEnd
import ar.melocoton.makeups.domain.validTargets
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.MonthlyStanding
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotStatusFilter
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * A request for the teacher's screen. [freeSpots] are the places left in the lesson the request would book
 * now; [standing] is information only: arrears do not block an approval (RN-13).
 */
data class MakeupRequestDetail(val request: MakeupRequestView, val freeSpots: Int, val standing: MonthlyStanding?)

/** CU-08 reads: the request detail, the lessons a counter-proposal can offer, and a student's own requests. */
@Service
@Transactional(readOnly = true)
class GetMakeupRequests(
    private val queries: MakeupRequestQueries,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val closures: LessonClosureRepository,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val students: StudentRepository,
    private val clock: Clock,
) {

    fun detail(requestId: Long): MakeupRequestDetail {
        val now = WorkshopTime.now(clock)
        val row = queries.findDetail(requestId) ?: throw MakeupRequestNotFound()
        val lesson = row.request.lessonToBook
        val standing = payments.findPayer(row.request.studentId)?.standing(settings.get().paymentDueDay, now.toLocalDate())
        return MakeupRequestDetail(
            request = row.viewAt(now),
            freeSpots = freeSpots(Slot.CAPACITY, bookings.occupancyOn(lesson.slotId, lesson.date)),
            standing = standing,
        )
    }

    /**
     * The lessons from today to today plus the make-up horizon, DI-156. That is only the bound of the list:
     * a counter-proposal accepts a later valid lesson (DI-146).
     */
    fun targetOptions(requestId: Long): MakeupTargets {
        val now = WorkshopTime.now(clock)
        val today = now.toLocalDate()
        val request = (queries.findDetail(requestId) ?: throw MakeupRequestNotFound()).request
        if (request.effectiveStatus(now) != MakeupRequestStatus.PENDING) {
            throw MakeupRequestStatusConflict("La solicitud ya no está pendiente.")
        }
        val lastLessonDate = (students.findById(request.studentId) ?: throw StudentNotFound()).lastLessonDate
        val lastDay = horizonEnd(today, settings.get().makeupHorizonDays)
        val listEnd = lastLessonDate?.let { minOf(it, lastDay) } ?: lastDay
        val lessons = targetLessonsBetween(bookings, closures, slots.findAll(SlotStatusFilter.ACTIVE), today, listEnd)
        val busyDates = bookings.activeLessonDates(request.studentId, today, listEnd)
        return MakeupTargets(
            horizonEnd = lastDay,
            lessons = validTargets(lessons, busyDates, horizonEnd = null, lastLessonDate = lastLessonDate, Slot.CAPACITY, now).map {
                MakeupTargetLesson(it.slotId, it.lessonDate, it.startTime, it.endTime, freeSpots(Slot.CAPACITY, it.occupancy))
            },
        )
    }

    fun listOwn(studentId: Long): List<MakeupRequestView> {
        val now = WorkshopTime.now(clock)
        return queries.findByStudent(studentId).map { it.viewAt(now) }
    }
}
