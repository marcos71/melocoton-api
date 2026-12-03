package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingNotFound
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.MakeupEntitlementStatus
import ar.melocoton.bookings.domain.entitlementStatusOf
import ar.melocoton.bookings.domain.requestDeadline
import ar.melocoton.bookings.domain.requestableFrom
import ar.melocoton.makeups.domain.AbsenceToRecover
import ar.melocoton.makeups.domain.requireRequestable
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Component
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * Loads what the absence rules of CU-07 need (arrears, entitlement of the month, window dates) and lets the
 * domain decide. Shared by the request and by the list of targets, so both answer the same way (RF-14, RF-15).
 * It takes no locks: the caller holds the ones it needs.
 */
@Component
class AbsenceEligibility(
    private val bookings: BookingRepository,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
) {

    /** The student's own booking; a missing one and another student's look the same. */
    fun ownedBooking(studentId: Long, bookingId: Long): Booking =
        bookings.findById(bookingId)?.takeIf { it.studentId == studentId } ?: throw BookingNotFound()

    /** @throws ar.melocoton.shared.domain.BusinessRuleViolation the first rule that forbids the request */
    fun requireEligible(student: Long, original: Booking, hasOpenRequest: Boolean, now: LocalDateTime) {
        val config = settings.get()
        val today = now.toLocalDate()
        val payer = payments.findPayer(student) ?: throw StudentNotFound()
        val owedMonths = payer.standing(config.paymentDueDay, today)?.owedMonths.orEmpty()
        val entitlement = entitlementStatusOf(YearMonth.from(original.lessonDate), bookings.findMakeupRecords(student), now)
        requireRequestable(
            absence = AbsenceToRecover(
                bookingId = original.id,
                recoverable = original.type == BookingType.FIXED && original.status == BookingStatus.ABSENT_RECOVERABLE,
                requestableFrom = requestableFrom(original.lessonDate),
                requestDeadline = requestDeadline(original.lessonDate, config.absenceMaxAgeMonths),
            ),
            owedMonths = owedMonths,
            entitlementAvailable = entitlement == MakeupEntitlementStatus.AVAILABLE,
            hasOpenRequest = hasOpenRequest,
            today = today,
        )
    }
}
