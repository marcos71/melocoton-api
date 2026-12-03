package ar.melocoton.bookings.domain

import ar.melocoton.shared.domain.BusinessErrorKind
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

class MakeupBookingsTest {

    private val start = LocalTime.of(18, 0)
    private val months = 3

    private fun d(date: String) = LocalDate.parse(date)
    private fun at(dateTime: String) = LocalDateTime.parse(dateTime)

    private fun makeupBooking(
        date: String = "2026-11-12",
        status: BookingStatus = BookingStatus.SCHEDULED,
        type: BookingType = BookingType.MAKEUP,
    ) = Booking(20, 5, 1, d(date), type, status, null, originalBookingId = 10)

    private fun absence(id: Long = 10, date: String = "2026-10-31", status: BookingStatus = BookingStatus.ABSENT_RECOVERABLE) =
        Booking(id, 5, 1, d(date), BookingType.FIXED, status, null)

    private fun record(
        original: String = "2026-10-31",
        date: String = "2026-11-05",
        status: BookingStatus = BookingStatus.PRESENT,
        late: Boolean = false,
        originalId: Long = 10,
        id: Long = 20,
    ) = MakeupRecord(id, originalId, d(original), d(date), status, late)

    private fun statusOf(month: String, makeups: List<MakeupRecord>, now: String) =
        entitlementStatusOf(YearMonth.parse(month), makeups, at(now))

    private fun shownStatusOf(
        month: String,
        now: String,
        absences: List<Booking> = emptyList(),
        makeups: List<MakeupRecord> = emptyList(),
        openRequestOriginalId: Long? = null,
    ) = monthEntitlementStatus(YearMonth.parse(month), absences, makeups, openRequestOriginalId, months, at(now))

    // ---- cancelling a make-up (RN-08, RF-18) ----

    @Test
    fun `CP07_cancellingExactly24HoursBeforeRestoresTheEntitlement`() {
        val booking = makeupBooking()

        val restored = booking.cancelMakeup(CancellationReason.STUDENT, start, false, at("2026-11-11T18:00"))

        assertThat(restored).isTrue()
        assertThat(booking.status).isEqualTo(BookingStatus.CANCELLED)
        assertThat(booking.cancellationReason).isEqualTo(CancellationReason.STUDENT)
        assertThat(booking.lateCancellation).isFalse()
    }

    @Test
    fun `CP07_cancelling23h59BeforeIsLate`() {
        val now = at("2026-11-11T18:01")

        assertThatThrownBy { makeupBooking().cancelMakeup(CancellationReason.STUDENT, start, false, now) }
            .isInstanceOfSatisfying(LateCancellationNotConfirmed::class.java) {
                assertThat(it.code).isEqualTo("late_cancellation_not_confirmed")
                assertThat(it.kind).isEqualTo(BusinessErrorKind.CONFLICT)
                assertThat(it.details).isEqualTo(LateCancellationDetails(requiresConfirmation = true))
            }

        val confirmed = makeupBooking()
        val restored = confirmed.cancelMakeup(CancellationReason.STUDENT, start, true, now)

        assertThat(restored).isFalse()
        assertThat(confirmed.status).isEqualTo(BookingStatus.CANCELLED)
        assertThat(confirmed.lateCancellation).isTrue()
    }

    @Test
    fun `RF18_cannotCancelAMakeupThatStarted`() {
        assertThatThrownBy {
            makeupBooking().cancelMakeup(CancellationReason.STUDENT, start, true, at("2026-11-12T18:00"))
        }.isInstanceOf(LessonAlreadyStarted::class.java)
    }

    @Test
    fun `RF18_onlyAScheduledMakeupCanBeCancelled`() {
        val notScheduled = makeupBooking(status = BookingStatus.PRESENT)
        val notMakeup = makeupBooking(type = BookingType.DROP_IN)

        listOf(notScheduled, notMakeup).forEach { booking ->
            assertThatThrownBy { booking.cancelMakeup(CancellationReason.STUDENT, start, true, at("2026-11-01T10:00")) }
                .isInstanceOfSatisfying(BookingStatusConflict::class.java) {
                    assertThat(it.message).isEqualTo("Solo se puede cancelar una recuperación programada.")
                }
        }
    }

    // ---- the request window (RN-14) ----

    @Test
    fun `CP05_requestWindowIsTheDayAfterToThreeMonthsInclusive`() {
        assertThat(requestableFrom(d("2026-08-05"))).isEqualTo(d("2026-08-06"))
        assertThat(requestDeadline(d("2026-08-05"), months)).isEqualTo(d("2026-11-05"))
    }

    @Test
    fun `RN14_deadlineClampsToTheEndOfTheMonth`() {
        assertThat(requestDeadline(d("2026-08-31"), months)).isEqualTo(d("2026-11-30"))
    }

    // ---- the entitlement of a month (RN-01, DI-147) ----

    @Test
    fun `CP08_attendingConsumesTheMonthOfTheAbsence`() {
        val makeups = listOf(record(original = "2026-10-31", date = "2026-11-05", status = BookingStatus.PRESENT))

        assertThat(statusOf("2026-10", makeups, "2026-11-10T12:00")).isEqualTo(MakeupEntitlementStatus.CONSUMED)
        assertThat(statusOf("2026-11", makeups, "2026-11-10T12:00")).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    @Test
    fun `RN01_aScheduledMakeupReservesTheMonth`() {
        val makeups = listOf(record(status = BookingStatus.SCHEDULED, date = "2026-11-20"))

        assertThat(statusOf("2026-10", makeups, "2026-11-10T12:00")).isEqualTo(MakeupEntitlementStatus.RESERVED)
    }

    @Test
    fun `RN01_anOnTimeCancellationLeavesItAvailable`() {
        val makeups = listOf(record(status = BookingStatus.CANCELLED, late = false))

        assertThat(statusOf("2026-10", makeups, "2026-11-10T12:00")).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    @Test
    fun `DI147_aMonthWithoutAbsencesExpiresAfterItsLastDaysWindow`() {
        assertThat(shownStatusOf("2026-09", "2026-12-30T12:00")).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
        assertThat(shownStatusOf("2026-09", "2026-12-31T12:00")).isEqualTo(MakeupEntitlementStatus.EXPIRED)
    }

    @Test
    fun `DI166_aMonthExpiresTheDayAfterItsAbsencesDeadline`() {
        val absences = listOf(absence(date = "2027-01-03"))

        assertThat(shownStatusOf("2027-01", "2027-04-03T12:00", absences)).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
        assertThat(shownStatusOf("2027-01", "2027-04-04T12:00", absences)).isEqualTo(MakeupEntitlementStatus.EXPIRED)
    }

    @Test
    fun `DI166_aMonthExpiresWhenItsLastAbsenceDoes`() {
        val absences = listOf(absence(id = 1, date = "2027-01-03"), absence(id = 2, date = "2027-01-20"))

        assertThat(shownStatusOf("2027-01", "2027-04-04T12:00", absences)).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
        assertThat(shownStatusOf("2027-01", "2027-04-21T12:00", absences)).isEqualTo(MakeupEntitlementStatus.EXPIRED)
    }

    @Test
    fun `DI166_D39_anOpenRequestKeepsAMonthFromExpiring`() {
        val absences = listOf(absence(id = 7, date = "2027-01-03"))

        assertThat(shownStatusOf("2027-01", "2027-04-10T12:00", absences, openRequestOriginalId = 7))
            .isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    @Test
    fun `DI166_aScheduledMakeupKeepsAMonthReservedPastTheDeadline`() {
        val absences = listOf(absence(id = 10, date = "2027-01-03"))
        val makeups = listOf(record(original = "2027-01-03", originalId = 10, date = "2027-04-20", status = BookingStatus.SCHEDULED))

        assertThat(shownStatusOf("2027-01", "2027-04-10T12:00", absences, makeups)).isEqualTo(MakeupEntitlementStatus.RESERVED)
    }

    @Test
    fun `DI166_aNotRecoverableAbsenceCountsForExpiry`() {
        val absences = listOf(absence(date = "2027-01-03", status = BookingStatus.NOT_RECOVERABLE))

        assertThat(shownStatusOf("2027-01", "2027-04-04T12:00", absences)).isEqualTo(MakeupEntitlementStatus.EXPIRED)
    }

    @Test
    fun `DI147_consumedOrReservedWinOverExpired`() {
        val now = "2027-03-01T12:00"
        val consumed = listOf(record(original = "2026-09-10", date = "2026-09-20", status = BookingStatus.ABSENT))
        val reserved = listOf(record(original = "2026-09-10", date = "2027-03-10", status = BookingStatus.SCHEDULED))

        assertThat(statusOf("2026-09", consumed, now)).isEqualTo(MakeupEntitlementStatus.CONSUMED)
        assertThat(statusOf("2026-09", reserved, now)).isEqualTo(MakeupEntitlementStatus.RESERVED)
    }

    @Test
    fun `D37_anUnrecordedMakeupConsumesTheMonth`() {
        val makeups = listOf(record(date = "2026-11-05", status = BookingStatus.SCHEDULED))

        assertThat(statusOf("2026-10", makeups, "2026-11-06T12:00")).isEqualTo(MakeupEntitlementStatus.CONSUMED)
    }

    @Test
    fun `DI147_monthsShownAreTheCurrentAndThreePrevious`() {
        assertThat(entitlementMonthsShown(d("2026-12-03"), months)).containsExactly(
            YearMonth.of(2026, 12), YearMonth.of(2026, 11), YearMonth.of(2026, 10), YearMonth.of(2026, 9),
        )
    }

    @Test
    fun `DI147_recoverableAbsencesCountsOnlyEffectiveOnes`() {
        val now = at("2026-12-03T12:00")
        val absences = listOf(
            absence(id = 1, date = "2026-11-03"),
            absence(id = 2, date = "2026-11-10"),
            absence(id = 3, date = "2026-10-06"),
            absence(id = 4, date = "2026-10-13"),
        )
        // October is consumed by a make-up of absence 3, so absences 3 and 4 read Not recoverable.
        val makeups = listOf(record(original = "2026-10-06", originalId = 3, date = "2026-10-20", status = BookingStatus.ABSENT))

        val result = monthEntitlements(absences, makeups, null, months, now)

        assertThat(result.map { it.entitlementMonth }).containsExactlyElementsOf(entitlementMonthsShown(now.toLocalDate(), months))
        assertThat(result.first { it.entitlementMonth == YearMonth.of(2026, 11) }.recoverableAbsences).isEqualTo(2)
        assertThat(result.first { it.entitlementMonth == YearMonth.of(2026, 10) }.recoverableAbsences).isEqualTo(0)
        assertThat(result.first { it.entitlementMonth == YearMonth.of(2026, 10) }.status)
            .isEqualTo(MakeupEntitlementStatus.CONSUMED)
    }

    // ---- the result of a make-up on the original (RN-10, D-37, DI-106) ----

    @Test
    fun `CP06_presentInTheMakeupMakesTheOriginalMadeUp`() {
        val original = absence()

        val consumed = original.applyMakeupResult(makeupBooking(status = BookingStatus.PRESENT))

        assertThat(consumed).isTrue()
        assertThat(original.status).isEqualTo(BookingStatus.MADE_UP)
    }

    @Test
    fun `RN10_absentOrLateCancelledMakeupLosesTheOriginal`() {
        listOf(BookingStatus.ABSENT, BookingStatus.UNRECORDED).forEach { result ->
            val original = absence()
            assertThat(original.applyMakeupResult(makeupBooking(status = result))).isTrue()
            assertThat(original.status).isEqualTo(BookingStatus.NOT_RECOVERABLE)
        }

        val lateCancelled = makeupBooking()
        lateCancelled.cancelMakeup(CancellationReason.STUDENT, start, true, at("2026-11-12T10:00"))
        val original = absence()
        assertThat(original.applyMakeupResult(lateCancelled)).isTrue()
        assertThat(original.status).isEqualTo(BookingStatus.NOT_RECOVERABLE)
    }

    @Test
    fun `RN10_anOnTimeCancellationOrAScheduledMakeupChangesNothing`() {
        val onTime = makeupBooking()
        onTime.cancelMakeup(CancellationReason.STUDENT, start, false, at("2026-11-01T10:00"))

        listOf(onTime, makeupBooking()).forEach { makeup ->
            val original = absence()
            assertThat(original.applyMakeupResult(makeup)).isFalse()
            assertThat(original.status).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
        }
    }

    @Test
    fun `DI106_latePresentRevertsNotRecoverableToMadeUp`() {
        val original = absence(status = BookingStatus.NOT_RECOVERABLE)

        original.applyMakeupResult(makeupBooking(status = BookingStatus.PRESENT))

        assertThat(original.status).isEqualTo(BookingStatus.MADE_UP)
    }

    @Test
    fun `RN10_aMakeupOfAnotherAbsenceIsRejected`() {
        assertThatThrownBy { absence(id = 99).applyMakeupResult(makeupBooking()) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    // ---- the effective status of an absence (RN-21, D-39) ----

    private fun effective(absenceDate: String, now: String, makeups: List<MakeupRecord> = emptyList(), open: Boolean = false) =
        effectiveAbsenceStatus(10, BookingStatus.ABSENT_RECOVERABLE, d(absenceDate), makeups, open, months, at(now))

    @Test
    fun `CP05_anExpiredAbsenceWithoutRequestReadsNotRecoverable`() {
        assertThat(effective("2026-08-05", "2026-11-05T12:00")).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
        assertThat(effective("2026-08-05", "2026-11-06T12:00")).isEqualTo(BookingStatus.NOT_RECOVERABLE)
    }

    @Test
    fun `D39_anOpenRequestKeepsAnExpiredAbsenceRecoverable`() {
        assertThat(effective("2026-08-05", "2026-11-20T12:00", open = true)).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)

        val scheduled = listOf(record(original = "2026-08-05", date = "2026-11-25", status = BookingStatus.SCHEDULED))
        assertThat(effective("2026-08-05", "2026-11-20T12:00", makeups = scheduled)).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
    }

    @Test
    fun `D37_anUnrecordedMakeupReadsTheOriginalNotRecoverable`() {
        val unrecorded = listOf(record(original = "2026-10-31", date = "2026-11-05", status = BookingStatus.SCHEDULED))

        assertThat(effective("2026-10-31", "2026-11-06T12:00", makeups = unrecorded)).isEqualTo(BookingStatus.NOT_RECOVERABLE)
    }

    @Test
    fun `D37_anAbsenceInAConsumedMonthReadsNotRecoverable`() {
        val consumed = listOf(record(original = "2026-10-06", originalId = 3, date = "2026-10-20", status = BookingStatus.PRESENT))

        assertThat(effective("2026-10-31", "2026-11-06T12:00", makeups = consumed)).isEqualTo(BookingStatus.NOT_RECOVERABLE)
    }
}
