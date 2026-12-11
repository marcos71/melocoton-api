package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.PrepaymentStatus
import ar.melocoton.bookings.domain.prepaymentStatusOf
import ar.melocoton.bookings.domain.requireFreePlace
import ar.melocoton.bookings.domain.requireNotAlreadyBooked
import ar.melocoton.bookings.domain.requireNotClosed
import ar.melocoton.bookings.domain.requireValidDropInDate
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.slots.domain.SlotNotFound
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/**
 * A drop-in booking just created, with its prepayment status. A payment can only be recorded against a booking that
 * already exists (D-49), so a new booking is always [PrepaymentStatus.NOT_PREPAID].
 */
data class DropInBooking(val booking: Booking) {
    val prepaymentStatus: PrepaymentStatus = requireNotNull(prepaymentStatusOf(BookingType.DROP_IN, prepaid = false))
}

/**
 * RF-09, RF-11, D-43, DI-41, DI-44: the lead teacher books a drop-in class for a drop-in student.
 * The capacity is checked while holding the slot lock, so two requests for the last place cannot both
 * pass (CP-01). The result says whether the class is prepaid, so the teacher is warned when it is not (CU-04 3d,
 * DI-125); the warning never blocks the booking (D-14).
 *
 * A debt from a closed monthly span blocks the booking until it is paid (DI-110, DI-175).
 *
 * A closed lesson is not given, so it cannot be booked (RF-51). That is read under the slot lock, the same lock the closure takes.
 *
 * Lock order: the student, then the slot.
 */
@Service
class BookDropInClass(
    private val students: StudentRepository,
    private val slots: SlotRepository,
    private val bookings: BookingRepository,
    private val closures: LessonClosureRepository,
    private val settings: SettingsRepository,
    private val payments: PaymentQueries,
    private val clock: Clock,
) {
    @Transactional
    fun book(studentId: Long, slotId: Long, lessonDate: LocalDate): DropInBooking {
        val now = WorkshopTime.now(clock)
        val student = students.lockById(studentId) ?: throw StudentNotFound()
        student.requireCanBookDropIn()
        requireNoDebtFromClosedSpans(payments, studentId, settings.get().paymentDueDay, now.toLocalDate())

        val slot = slots.lockById(slotId) ?: throw SlotNotFound()
        slot.requireAcceptsBookings()
        requireValidDropInDate(slot.dayOfWeek, slot.startTime, lessonDate, now)
        requireNotClosed(closures.exists(slotId, lessonDate))
        requireNotAlreadyBooked(bookings.existingStudentBookings(studentId, slotId, lessonDate, lessonDate))
        requireFreePlace(Slot.CAPACITY, bookings.occupancyOn(slotId, lessonDate))

        return DropInBooking(bookings.createDropIn(studentId, slotId, lessonDate))
    }
}
