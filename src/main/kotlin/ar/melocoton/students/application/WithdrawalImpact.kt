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
import ar.melocoton.students.domain.isCancelledByWithdrawal
import ar.melocoton.students.domain.requireNotScheduled
import ar.melocoton.students.domain.requireNotWithdrawn
import ar.melocoton.students.domain.withdrawalEffectiveDate
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** The open make-up request a withdrawal would close, and the lesson it would book. */
data class OpenMakeupRequestSummary(val requestId: Long, val slotId: Long, val lessonDate: LocalDate)

/**
 * What withdrawing a student takes away or leaves behind, for the lead teacher to see before confirming (CU-11, RF-21).
 * The bookings are the scheduled ones whose lesson has not started. [fixedBookings], [dropInBookings], [makeupBookings]
 * and [openMakeupRequest] are what the withdrawal cancels: everything when it is immediate, only what is on or after
 * [effectiveDate] when it is scheduled (DI-187, DI-189). The rest the student still attends is in [keptBookings] and
 * [keptMakeupRequest]. [effectiveDate] is null when the withdrawal would be immediate.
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
    val effectiveDate: LocalDate?,
    val keptBookings: List<UpcomingLesson>,
    val keptMakeupRequest: OpenMakeupRequestSummary?,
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

    /**
     * The payer is read without a lock: this is a preview, and the confirmation decides again under the student lock.
     *
     * @throws StudentNotFound the id is not a student's
     * @throws ar.melocoton.students.domain.StudentAlreadyInactive the student is inactive
     * @throws ar.melocoton.students.domain.WithdrawalScheduled the withdrawal is already scheduled
     */
    fun read(studentId: Long, now: LocalDateTime): WithdrawalImpact {
        val profile = students.findProfileWithLessons(studentId, now) ?: throw StudentNotFound()
        requireNotWithdrawn(profile.active)
        requireNotScheduled(profile.withdrawalEffectiveDate)
        val today = now.toLocalDate()
        val payer = payments.findPayer(studentId)
        val standing = payer?.standing(settings.get().paymentDueDay, today)
        val currentMonthPaid = payer?.account?.currentMonthPaid(today) ?: false
        val effectiveDate = withdrawalEffectiveDate(profile.enrollmentType, currentMonthPaid, today)
        val (cancelledLessons, keptLessons) = profile.upcomingLessons.partition { isCancelledByWithdrawal(it.lessonDate, effectiveDate) }
        val openRequest = makeupRequests.openRequestSummaryOf(studentId, now)
        val requestIsCancelled = openRequest != null && isCancelledByWithdrawal(openRequest.lessonDate, effectiveDate)
        return WithdrawalImpact(
            studentId = profile.id,
            name = profile.name,
            fixedSlot = profile.fixedSlot,
            fixedBookings = cancelledLessons.filter { it.type == BookingType.FIXED },
            dropInBookings = cancelledLessons.filter { it.type == BookingType.DROP_IN },
            makeupBookings = cancelledLessons.filter { it.type == BookingType.MAKEUP },
            openMakeupRequest = openRequest.takeIf { requestIsCancelled },
            unfinishedPieces = students.findUnfinishedPieces(studentId),
            owedMonths = standing?.owedMonths.orEmpty(),
            currentMonthPaid = currentMonthPaid,
            pendingWithdrawalRequestId = withdrawalRequests.findByStudent(studentId).firstOrNull { it.status == WithdrawalRequestStatus.PENDING }?.id,
            effectiveDate = effectiveDate,
            keptBookings = keptLessons,
            keptMakeupRequest = openRequest.takeUnless { requestIsCancelled },
        )
    }
}
