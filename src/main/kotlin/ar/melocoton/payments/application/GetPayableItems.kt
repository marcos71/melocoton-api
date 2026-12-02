package ar.melocoton.payments.application

import ar.melocoton.payments.application.port.DropInBookingPayment
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.PayablePeriod
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** What the payment form offers for a student: months and drop-in classes that can be paid now. */
data class PayableItems(
    val enrollmentType: EnrollmentType,
    val periods: List<PayablePeriod>,
    val dropInBookings: List<DropInBookingPayment>,
)

/**
 * CU-16 step 2: the months and classes to choose from, oldest first so the oldest owed month is the default
 * (DI-127). An inactive student cannot pay, so nothing is offered (DI-112, DI-122).
 */
@Service
@Transactional(readOnly = true)
class GetPayableItems(
    private val queries: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    fun get(studentId: Long): PayableItems {
        val payer = queries.findPayer(studentId) ?: throw StudentNotFound()
        return PayableItems(
            enrollmentType = payer.enrollmentType,
            periods = payer.payablePeriods(settings.get().paymentDueDay, WorkshopTime.now(clock).toLocalDate()),
            dropInBookings = payer.payableDropInBookings(queries.findDropInBookings(studentId)),
        )
    }
}
