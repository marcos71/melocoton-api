package ar.melocoton.bookings.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime

class SettleAbsenceTest {

    private val months = 3
    private val absenceDate = LocalDate.of(2026, 8, 5)

    private fun absence(status: BookingStatus = BookingStatus.ABSENT_RECOVERABLE) =
        Booking(10, 5, 1, absenceDate, BookingType.FIXED, status, null)

    private fun at(dateTime: String) = LocalDateTime.parse(dateTime)

    @Test
    fun `RF60_settleAbsence_threeMonthsAndOneDayOld_becomesNotRecoverable`() {
        val absence = absence()

        val changed = absence.settleAbsence(emptyList(), hasOpenRequest = false, months, at("2026-11-06T12:00"))

        assertThat(changed).isTrue()
        assertThat(absence.status).isEqualTo(BookingStatus.NOT_RECOVERABLE)
    }

    @Test
    fun `RF60_settleAbsence_lastRequestableDay_staysRecoverable`() {
        val absence = absence()

        val changed = absence.settleAbsence(emptyList(), hasOpenRequest = false, months, at("2026-11-05T23:59"))

        assertThat(changed).isFalse()
        assertThat(absence.status).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
    }

    @Test
    fun `RF60_settleAbsence_withOpenRequest_staysRecoverable`() {
        val absence = absence()

        val changed = absence.settleAbsence(emptyList(), hasOpenRequest = true, months, at("2026-11-20T12:00"))

        assertThat(changed).isFalse()
        assertThat(absence.status).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
    }

    @Test
    fun `RF60_settleAbsence_withScheduledMakeup_staysRecoverable`() {
        val absence = absence()
        val scheduled = MakeupRecord(20, 10, absenceDate, LocalDate.of(2026, 11, 25), BookingStatus.SCHEDULED, false)

        val changed = absence.settleAbsence(listOf(scheduled), hasOpenRequest = false, months, at("2026-11-20T12:00"))

        assertThat(changed).isFalse()
        assertThat(absence.status).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
    }

    @Test
    fun `RF60_settleAbsence_notAnAbsence_unchanged`() {
        val booking = absence(status = BookingStatus.PRESENT)

        val changed = booking.settleAbsence(emptyList(), hasOpenRequest = false, months, at("2027-06-01T12:00"))

        assertThat(changed).isFalse()
        assertThat(booking.status).isEqualTo(BookingStatus.PRESENT)
    }
}
