package ar.melocoton.bookings.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class WorkshopCancellationTest {

    private val start = LocalTime.of(18, 0)
    private val lessonDate = LocalDate.of(2026, 11, 20)

    private fun booking(
        status: BookingStatus = BookingStatus.SCHEDULED,
        type: BookingType = BookingType.FIXED,
    ) = Booking(1, 5, 1, lessonDate, type, status, null)

    @Test
    fun `RF22_cancelForCancelsAScheduledFutureBooking`() {
        val booking = booking()

        val cancelled = booking.cancelFor(CancellationReason.WITHDRAWAL, start, LocalDateTime.of(2026, 11, 19, 10, 0))

        assertThat(cancelled).isTrue()
        assertThat(booking.status).isEqualTo(BookingStatus.CANCELLED)
        assertThat(booking.cancellationReason).isEqualTo(CancellationReason.WITHDRAWAL)
    }

    @Test
    fun `RF22_cancelForSkipsAStartedLesson`() {
        val booking = booking()

        val cancelled = booking.cancelFor(CancellationReason.WITHDRAWAL, start, LocalDateTime.of(2026, 11, 20, 18, 0))

        assertThat(cancelled).isFalse()
        assertThat(booking.status).isEqualTo(BookingStatus.SCHEDULED)
        assertThat(booking.cancellationReason).isNull()
    }

    @Test
    fun `RF22_cancelForSkipsANonScheduledBooking`() {
        val booking = booking(status = BookingStatus.ABSENT_RECOVERABLE)

        assertThat(booking.cancelFor(CancellationReason.WITHDRAWAL, start, LocalDateTime.of(2026, 11, 19, 10, 0))).isFalse()
        assertThat(booking.status).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
    }

    @Test
    fun `RF06_slotDeactivationCancellationIsNeverLate`() {
        val makeup = booking(type = BookingType.MAKEUP)

        // Two hours before the lesson: a student's own cancellation would be late (RN-08).
        makeup.cancelFor(CancellationReason.SLOT_DEACTIVATED, start, LocalDateTime.of(2026, 11, 20, 16, 0))

        assertThat(makeup.status).isEqualTo(BookingStatus.CANCELLED)
        assertThat(makeup.lateCancellation).isFalse()
    }

    @Test
    fun `RF22_cancelForRejectsReasonsThatAreNotTheWorkshops`() {
        assertThatThrownBy { booking().cancelFor(CancellationReason.STUDENT, start, LocalDateTime.of(2026, 11, 19, 10, 0)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
