package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.MakeupCandidateKind
import ar.melocoton.bookings.domain.effectiveAbsenceStatus
import ar.melocoton.bookings.domain.effectiveStatus
import ar.melocoton.bookings.domain.visibleRequestDeadline
import ar.melocoton.makeups.application.port.CalendarBookingRow
import ar.melocoton.makeups.application.port.CalendarQueries
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

/** A booking of the calendar with the status it has now (RN-21). */
data class CalendarBooking(
    val id: Long,
    val lessonDate: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val type: BookingType,
    val status: BookingStatus,
    val cancellationReason: CancellationReason?,
    /** The teacher's reason, only for a booking cancelled by a lesson closure (RF-51). */
    val closureReason: String?,
    val originalBookingId: Long?,
    val originalLessonDate: LocalDate?,
    /** DI-243: for a make-up, what it recovers (DI-215); null otherwise. */
    val originalKind: MakeupCandidateKind?,
    /** Only for an absence that can still be recovered, or a closed lesson whose exceptional make-up is available (RF-13, RF-63). */
    val requestDeadline: LocalDate?,
)

/** CU-06: the bookings of a month. Read only: it takes no locks. */
@Service
@Transactional(readOnly = true)
class GetCalendar(
    private val students: StudentQueries,
    private val calendar: CalendarQueries,
    private val bookings: BookingRepository,
    private val requests: MakeupRequestQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    fun month(studentId: Long, month: YearMonth): List<CalendarBooking> {
        if (students.findProfile(studentId) == null) throw StudentNotFound()
        val now = WorkshopTime.now(clock)
        val maxAgeMonths = settings.get().absenceMaxAgeMonths
        val makeups = bookings.findMakeupRecords(studentId)
        val openRequestOriginalId = requests.openRequestOriginalId(studentId, now)
        return calendar.findBookings(studentId, month.atDay(1), month.atEndOfMonth()).map { row ->
            val status = effectiveAbsenceStatus(
                row.id, effectiveStatus(row.status, row.lessonDate, now), row.lessonDate, makeups,
                row.id == openRequestOriginalId, maxAgeMonths, now,
            )
            val requestDeadline = visibleRequestDeadline(
                row.id, row.type, row.cancellationReason, status, row.lessonDate, makeups,
                row.id == openRequestOriginalId, maxAgeMonths, now,
            )
            row.toCalendarBooking(status, requestDeadline)
        }
    }

    private fun CalendarBookingRow.toCalendarBooking(status: BookingStatus, requestDeadline: LocalDate?) = CalendarBooking(
        id, lessonDate, startTime, endTime, type, status, cancellationReason, closureReason, originalBookingId, originalLessonDate, originalKind, requestDeadline,
    )
}
