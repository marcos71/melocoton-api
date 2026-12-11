package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.bookings.domain.MakeupCandidateKind
import ar.melocoton.bookings.domain.MakeupEntitlementStatus
import ar.melocoton.bookings.domain.effectiveAbsenceStatus
import ar.melocoton.bookings.domain.entitlementStatusOf
import ar.melocoton.bookings.domain.exceptionalCandidateStatus
import ar.melocoton.bookings.domain.freeSpots
import ar.melocoton.bookings.domain.makeupRequestableFrom
import ar.melocoton.bookings.domain.requestDeadline
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.domain.horizonEnd
import ar.melocoton.makeups.domain.validTargets
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotStatusFilter
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.lastLessonDate
import ar.melocoton.students.domain.requireCanRequestMakeup
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/**
 * A booking the student can still ask to recover, with its window and the state of its right (RF-14).
 * For an EXCEPTIONAL one [entitlementMonth] is null (RN-01 does not apply) and [entitlementStatus] is the state of
 * the exceptional make-up itself (DI-217).
 */
data class MakeupCandidate(
    val bookingId: Long,
    val lessonDate: LocalDate,
    val startTime: LocalTime,
    val kind: MakeupCandidateKind,
    val requestableFrom: LocalDate,
    val requestDeadline: LocalDate,
    val entitlementMonth: YearMonth?,
    val entitlementStatus: MakeupEntitlementStatus,
)

/** A lesson a make-up can be requested for, with the places left. */
data class MakeupTargetLesson(
    val slotId: Long,
    val lessonDate: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val freeSpots: Int,
)

/** The lessons on offer up to [horizonEnd], the last day a make-up can be requested for (DI-146). */
data class MakeupTargets(val horizonEnd: LocalDate, val lessons: List<MakeupTargetLesson>)

/** CU-07 steps 1 and 2: what the student can recover and where. Read only: it takes no locks. */
@Service
@Transactional(readOnly = true)
class ListMakeupOptions(
    private val students: StudentQueries,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val closures: LessonClosureRepository,
    private val requests: MakeupRequestQueries,
    private val settings: SettingsRepository,
    private val eligibility: AbsenceEligibility,
    private val clock: Clock,
) {

    fun candidates(studentId: Long): List<MakeupCandidate> {
        if (students.findProfile(studentId) == null) throw StudentNotFound()
        val now = WorkshopTime.now(clock)
        val maxAgeMonths = settings.get().absenceMaxAgeMonths
        val makeups = bookings.findMakeupRecords(studentId)
        val openRequestOriginalId = requests.openRequestOriginalId(studentId, now)
        val startTimes = slots.findAll(SlotStatusFilter.ALL).associate { it.id to it.startTime }
        fun startTimeOf(booking: Booking) =
            checkNotNull(startTimes[booking.slotId]) { "Slot ${booking.slotId} of booking ${booking.id} disappeared" }

        val absences = bookings.findRecoverableAbsences(studentId)
            .filter {
                effectiveAbsenceStatus(
                    it.id, it.status, it.lessonDate, makeups, it.id == openRequestOriginalId, maxAgeMonths, now,
                ) == BookingStatus.ABSENT_RECOVERABLE
            }
            .map {
                val month = YearMonth.from(it.lessonDate)
                MakeupCandidate(
                    bookingId = it.id,
                    lessonDate = it.lessonDate,
                    startTime = startTimeOf(it),
                    kind = MakeupCandidateKind.ABSENCE,
                    requestableFrom = makeupRequestableFrom(it, closure = null),
                    requestDeadline = requestDeadline(it.lessonDate, maxAgeMonths),
                    entitlementMonth = month,
                    entitlementStatus = entitlementStatusOf(month, makeups, now),
                )
            }
        val exceptionalOriginals = bookings.findExceptionalOriginals(studentId)
        val closuresByLesson = closures.findByLessons(exceptionalOriginals.map { LessonKey(it.slotId, it.lessonDate) })
        val exceptionals = exceptionalOriginals.mapNotNull {
            val status = exceptionalCandidateStatus(
                it.id, it.status, it.lessonDate, makeups, it.id == openRequestOriginalId, maxAgeMonths, now,
            ) ?: return@mapNotNull null
            MakeupCandidate(
                bookingId = it.id,
                lessonDate = it.lessonDate,
                startTime = startTimeOf(it),
                kind = MakeupCandidateKind.EXCEPTIONAL,
                requestableFrom = makeupRequestableFrom(it, closuresByLesson[LessonKey(it.slotId, it.lessonDate)]),
                requestDeadline = requestDeadline(it.lessonDate, maxAgeMonths),
                entitlementMonth = null,
                entitlementStatus = status,
            )
        }
        return (absences + exceptionals).sortedBy { it.lessonDate }
    }

    fun targets(studentId: Long, originalBookingId: Long): MakeupTargets {
        val now = WorkshopTime.now(clock)
        val today = now.toLocalDate()
        val lastLessonDate = lastLessonDateOf(requireCanRequest(studentId))
        val original = eligibility.ownedBooking(studentId, originalBookingId)
        eligibility.requireEligible(studentId, original, hasOpenRequest = requests.openRequestOriginalId(studentId, now) != null, now = now)

        val lastDay = horizonEnd(today, settings.get().makeupHorizonDays)
        val activeSlots = slots.findAll(SlotStatusFilter.ACTIVE)
        val listEnd = lastLessonDate?.let { minOf(it, lastDay) } ?: lastDay
        val lessons = targetLessonsBetween(bookings, closures, activeSlots, today, listEnd)
        val busyDates = bookings.activeLessonDates(studentId, today, listEnd)
        return MakeupTargets(
            horizonEnd = lastDay,
            lessons = validTargets(lessons, busyDates, lastDay, lastLessonDate, Slot.CAPACITY, now).map {
                MakeupTargetLesson(it.slotId, it.lessonDate, it.startTime, it.endTime, freeSpots(Slot.CAPACITY, it.occupancy))
            },
        )
    }

    private fun requireCanRequest(studentId: Long): StudentProfile {
        val profile = students.findProfile(studentId) ?: throw StudentNotFound()
        requireCanRequestMakeup(profile.enrollmentType, profile.active)
        return profile
    }

    private fun lastLessonDateOf(profile: StudentProfile) = lastLessonDate(profile.withdrawalEffectiveDate)
}
