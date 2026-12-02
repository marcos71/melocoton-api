package ar.melocoton.payments.application

import ar.melocoton.payments.application.port.DropInBookingPayment
import ar.melocoton.payments.application.port.PaymentListItem
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.MonthlyStanding
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * A student's payments and where they stand. [monthlyStanding] is null for a drop-in or an inactive student
 * (DI-121, DI-122); [dropInBookings] are the drop-in classes that are not cancelled (DI-118), empty for a monthly student.
 */
data class StudentPayments(
    val enrollmentType: EnrollmentType,
    val monthlyStanding: MonthlyStanding?,
    val payments: List<PaymentListItem>,
    val dropInBookings: List<DropInBookingPayment>,
)

/**
 * CU-17 2c and RF-36: the payments of one student with their standing. The lead teacher reads any student;
 * the student reads their own through the session id, never an id from the request (DI-28).
 */
@Service
@Transactional(readOnly = true)
class GetStudentPayments(
    private val queries: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    fun get(studentId: Long): StudentPayments {
        val payer = queries.findPayer(studentId) ?: throw StudentNotFound()
        return StudentPayments(
            enrollmentType = payer.enrollmentType,
            monthlyStanding = payer.standing(settings.get().paymentDueDay, WorkshopTime.now(clock).toLocalDate()),
            payments = queries.findByStudent(studentId),
            dropInBookings = payer.listedDropInBookings(queries.findDropInBookings(studentId)),
        )
    }
}
