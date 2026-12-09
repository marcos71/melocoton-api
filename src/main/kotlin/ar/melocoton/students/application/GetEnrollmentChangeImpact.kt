package ar.melocoton.students.application

import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.FixedSlotSummary
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.UpcomingLesson
import ar.melocoton.students.application.port.WithdrawalRequestQueries
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.WithdrawalRequestStatus
import ar.melocoton.students.domain.requireCanChangeEnrollmentType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** A drop-in booking that a change to monthly would cancel, and whether it is already paid. */
data class DropInBookingImpact(val lesson: UpcomingLesson, val prepaid: Boolean)

/**
 * What changing the enrollment type does (CU-02 M1, RF-05, D-26, DI-136). To drop-in: the fixed slot, the future fixed
 * and make-up bookings, the open request and the pending withdrawal request (DI-190). To monthly: the future drop-in
 * bookings and their prepayment.
 */
data class EnrollmentChangeImpact(
    val studentId: Long,
    val name: String,
    val from: EnrollmentType,
    val to: EnrollmentType,
    val fixedSlot: FixedSlotSummary?,
    val fixedBookings: List<UpcomingLesson>,
    val makeupBookings: List<UpcomingLesson>,
    val openMakeupRequest: OpenMakeupRequestSummary?,
    val pendingWithdrawalRequest: Boolean,
    val dropInBookings: List<DropInBookingImpact>,
)

/** CU-02 M1: the lead teacher previews an enrollment change before confirming it. */
@Service
class GetEnrollmentChangeImpact(
    private val students: StudentQueries,
    private val payments: PaymentQueries,
    private val makeupRequests: MakeupRequestRepository,
    private val withdrawalRequests: WithdrawalRequestQueries,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun get(studentId: Long, to: EnrollmentType): EnrollmentChangeImpact {
        val now = WorkshopTime.now(clock)
        val profile = students.findProfileWithLessons(studentId, now) ?: throw StudentNotFound()
        requireCanChangeEnrollmentType(profile.enrollmentType, profile.active, to, profile.withdrawalEffectiveDate)
        val lessons = profile.upcomingLessons
        val toDropIn = to == EnrollmentType.DROP_IN
        return EnrollmentChangeImpact(
            studentId = profile.id,
            name = profile.name,
            from = profile.enrollmentType,
            to = to,
            fixedSlot = profile.fixedSlot.takeIf { toDropIn },
            fixedBookings = lessons.filter { toDropIn && it.type == BookingType.FIXED },
            makeupBookings = lessons.filter { toDropIn && it.type == BookingType.MAKEUP },
            openMakeupRequest = if (toDropIn) makeupRequests.openRequestSummaryOf(studentId, now) else null,
            pendingWithdrawalRequest = toDropIn && hasPendingWithdrawalRequest(studentId),
            dropInBookings = if (toDropIn) emptyList() else dropInImpactOf(studentId, lessons),
        )
    }

    private fun hasPendingWithdrawalRequest(studentId: Long) =
        withdrawalRequests.findByStudent(studentId).any { it.status == WithdrawalRequestStatus.PENDING }

    private fun dropInImpactOf(studentId: Long, lessons: List<UpcomingLesson>): List<DropInBookingImpact> {
        val prepaidById = payments.findDropInBookings(studentId).associate { it.id to it.prepaid }
        return lessons.filter { it.type == BookingType.DROP_IN }
            .map { DropInBookingImpact(it, prepaid = prepaidById[it.bookingId] ?: false) }
    }
}
