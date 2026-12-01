package ar.melocoton.payments.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class DropInBookingsTest {

    private data class Booking(val id: Long, val cancelled: Boolean)

    private val bookings = listOf(Booking(1, cancelled = false), Booking(2, cancelled = true), Booking(3, cancelled = false))

    @Test
    fun DI118_cancelledDropInClassesAreNeitherOfferedNorListed() {
        val offered = payableDropInBookingsOf(active = true, bookings = bookings) { it.cancelled }
        val listed = listedDropInBookingsOf(monthly = false, bookings = bookings) { it.cancelled }

        assertThat(offered.map { it.id }).containsExactly(1, 3)
        assertThat(listed.map { it.id }).containsExactly(1, 3)
    }

    @Test
    fun DI112_anInactivePayerIsOfferedNoDropInClass() {
        val offered = payableDropInBookingsOf(active = false, bookings = bookings) { it.cancelled }

        assertThat(offered).isEmpty()
    }

    @Test
    fun DI121_aMonthlyStudentListsNoDropInClass() {
        val listed = listedDropInBookingsOf(monthly = true, bookings = bookings) { it.cancelled }

        assertThat(listed).isEmpty()
    }

    @Test
    fun DI118_anActivePayerIsOfferedItsDropInClassesWhateverItsEnrollment() {
        // The payable list depends only on `active`: it takes no enrollment type at all.
        val offered = payableDropInBookingsOf(active = true, bookings = bookings) { it.cancelled }

        assertThat(offered).hasSize(2)
    }

    @Test
    fun DI118_anInactiveDropInStudentStillListsItsDropInClasses() {
        // The listed list depends only on `monthly`: being inactive does not hide the classes.
        val listed = listedDropInBookingsOf(monthly = false, bookings = bookings) { it.cancelled }

        assertThat(listed).hasSize(2)
    }
}
