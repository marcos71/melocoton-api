package ar.melocoton.students.application

import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.students.application.port.FixedSlotSummary
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.UnfinishedPiece
import ar.melocoton.students.application.port.UpcomingLesson
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.WithdrawalRequestStatus
import ar.melocoton.students.domain.requireNotWithdrawn
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** The open make-up request a withdrawal would close, and the lesson it would book. */
data class OpenMakeupRequestSummary(val requestId: Long, val slotId: Long, val lessonDate: LocalDate)

/**
 * What withdrawing a student takes away or leaves behind, for the lead teacher to see before confirming (CU-11, RF-21).
 * The bookings are the scheduled ones whose lesson has not started.
 */
data class WithdrawalImpact(
    val studentId: Long,
    val name: String,
    val fixedSlot: FixedSlotSummary?,
    val fixedBookings: List<UpcomingLesson>,
    val dropInBookings: List<UpcomingLesson>,
    val makeupBookings: List<UpcomingLesson>,
    val openMakeupRequest: OpenMakeupRequestSummary?,
    val unfinishedPieces: List<UnfinishedPiece>,
    val owedMonths: List<YearMonth>,
    val currentMonthPaid: Boolean,
    val pendingWithdrawalRequestId: Long?,
)

/** The student's open make-up request as stored and still open at [now] (a due one is already expired, RN-21). */
internal fun MakeupRequestRepository.openRequestSummaryOf(studentId: Long, now: LocalDateTime): OpenMakeupRequestSummary? =
    findOpenByStudent(studentId)?.takeIf { it.isOpen(now) }?.let {
        val lesson = it.lessonToBook
        OpenMakeupRequestSummary(it.id, lesson.slotId, lesson.date)
    }

/**
 * The read shared by the withdrawal preview and the request detail. A plain helper that each use case builds with
 * its ports; a use case never injects another one.
 */
internal class WithdrawalImpactReading(
    private val students: StudentQueries,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val makeupRequests: MakeupRequestRepository,
    private val withdrawalRequests: WithdrawalRequestQueries,
) {

    /** @throws StudentNotFound the id is not a student's. @throws ar.melocoton.students.domain.StudentAlreadyInactive the student is inactive */
    fun read(studentId: Long, now: LocalDateTime): WithdrawalImpact {
        val profile = students.findProfileWithLessons(studentId, now) ?: throw StudentNotFound()
        requireNotWithdrawn(profile.active)
        val today = now.toLocalDate()
        val payer = payments.findPayer(studentId)
        val standing = payer?.standing(settings.get().paymentDueDay, today)
        return WithdrawalImpact(
            studentId = profile.id,
            name = profile.name,
            fixedSlot = profile.fixedSlot,
            fixedBookings = profile.upcomingLessons.filter { it.type == BookingType.FIXED },
            dropInBookings = profile.upcomingLessons.filter { it.type == BookingType.DROP_IN },
            makeupBookings = profile.upcomingLessons.filter { it.type == BookingType.MAKEUP },
            openMakeupRequest = makeupRequests.openRequestSummaryOf(studentId, now),
            unfinishedPieces = students.findUnfinishedPieces(studentId),
            owedMonths = standing?.owedMonths.orEmpty(),
            currentMonthPaid = payer?.account?.currentMonthPaid(today) ?: false,
            pendingWithdrawalRequestId = withdrawalRequests.findByStudent(studentId).firstOrNull { it.status == WithdrawalRequestStatus.PENDING }?.id,
        )
    }
}
