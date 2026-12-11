package ar.melocoton.bookings.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

class ExceptionalMakeupTest {

    private val months = 3
    private val closedLesson = LocalDate.of(2026, 11, 10)
    private val originalId = 10L

    private fun at(dateTime: String) = LocalDateTime.parse(dateTime)

    private fun closed(
        status: BookingStatus = BookingStatus.CANCELLED,
        reason: CancellationReason? = CancellationReason.WORKSHOP_CLOSURE,
        type: BookingType = BookingType.FIXED,
    ) = Booking(originalId, 5, 1, closedLesson, type, status, reason)

    private fun record(
        status: BookingStatus,
        date: String = "2026-11-20",
        late: Boolean = false,
        exceptional: Boolean = true,
        originalOf: Long = originalId,
        original: LocalDate = closedLesson,
    ) = MakeupRecord(20, originalOf, original, LocalDate.parse(date), status, late, exceptional)

    private fun statusOf(
        makeups: List<MakeupRecord>,
        now: String = "2026-11-15T10:00",
        status: BookingStatus = BookingStatus.CANCELLED,
        open: Boolean = false,
    ) = exceptionalMakeupStatus(originalId, status, closedLesson, makeups, open, months, at(now))

    // ---- the month's entitlement is left alone ----

    @Test
    fun `RF63_exceptionalMakeupDoesNotUseTheMonthEntitlement`() {
        val month = YearMonth.of(2026, 11)
        val now = at("2026-12-01T10:00")
        for (makeup in listOf(
            record(BookingStatus.PRESENT),
            record(BookingStatus.ABSENT),
            record(BookingStatus.CANCELLED, late = true),
        )) {
            assertThat(entitlementStatusOf(month, listOf(makeup), now)).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
        }
    }

    @Test
    fun `RF63_anAbsenceOfTheMonthStaysRecoverableDespiteAConsumedExceptional`() {
        val absence = Booking(11, 5, 1, LocalDate.of(2026, 11, 3), BookingType.FIXED, BookingStatus.ABSENT_RECOVERABLE, null)

        val effective = effectiveAbsenceStatus(
            absence.id, absence.status, absence.lessonDate, listOf(record(BookingStatus.PRESENT)), false, months, at("2026-11-25T10:00"),
        )

        assertThat(effective).isEqualTo(BookingStatus.ABSENT_RECOVERABLE)
    }

    // ---- the state of the exceptional make-up ----

    @Test
    fun `RF63_exceptionalStatusAvailableWithoutMakeups`() {
        assertThat(statusOf(emptyList())).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    @Test
    fun `RF63_exceptionalStatusReservedWhileScheduled`() {
        assertThat(statusOf(listOf(record(BookingStatus.SCHEDULED)))).isEqualTo(MakeupEntitlementStatus.RESERVED)
    }

    @Test
    fun `RF63_exceptionalStatusConsumedByPresentAbsentAndLateCancel`() {
        for (makeup in listOf(
            record(BookingStatus.PRESENT),
            record(BookingStatus.ABSENT),
            record(BookingStatus.CANCELLED, late = true),
        )) {
            assertThat(statusOf(listOf(makeup))).isEqualTo(MakeupEntitlementStatus.CONSUMED)
        }
    }

    @Test
    fun `RF63_exceptionalStatusConsumedByAPastScheduledMakeupBeforeTheJobRuns`() {
        val past = record(BookingStatus.SCHEDULED, date = "2026-11-12")

        assertThat(statusOf(listOf(past), now = "2026-11-13T10:00")).isEqualTo(MakeupEntitlementStatus.CONSUMED)
    }

    @Test
    fun `RF63_exceptionalStatusConsumedWhenTheClosedBookingIsMadeUp`() {
        assertThat(statusOf(emptyList(), status = BookingStatus.MADE_UP)).isEqualTo(MakeupEntitlementStatus.CONSUMED)
    }

    @Test
    fun `RF63_exceptionalStatusReturnedAfterACancellationWith24HoursOrMore`() {
        assertThat(statusOf(listOf(record(BookingStatus.CANCELLED)))).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    @Test
    fun `RF63_exceptionalStatusReturnedAfterAWorkshopClosureOfTheTarget`() {
        // A workshop-side cancellation is never late (RN-08), whatever its reason.
        assertThat(statusOf(listOf(record(BookingStatus.CANCELLED, late = false)))).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    @Test
    fun `RF63_exceptionalStatusIgnoresMakeupsOfOtherBookings`() {
        assertThat(statusOf(listOf(record(BookingStatus.PRESENT, originalOf = 99)))).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    @Test
    fun `RF63_exceptionalStatusExpiresTheDayAfterTheDeadline`() {
        assertThat(statusOf(emptyList(), now = "2027-02-11T09:00")).isEqualTo(MakeupEntitlementStatus.EXPIRED)
    }

    @Test
    fun `RF63_exceptionalStatusDeadlineIsInclusive`() {
        assertThat(statusOf(emptyList(), now = "2027-02-10T23:00")).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    @Test
    fun `RF63_exceptionalStatusDoesNotExpireWithAnOpenRequest`() {
        assertThat(statusOf(emptyList(), now = "2027-03-01T09:00", open = true)).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
    }

    // ---- the closed booking ----

    @Test
    fun `TT40_presentInTheExceptionalMakeupMakesTheClosedBookingMadeUp`() {
        val original = closed()
        val makeup = Booking(20, 5, 1, LocalDate.of(2026, 11, 20), BookingType.MAKEUP, BookingStatus.PRESENT, null, originalBookingId = originalId)

        val consumed = original.applyMakeupResult(makeup)

        assertThat(consumed).isFalse()
        assertThat(original.status).isEqualTo(BookingStatus.MADE_UP)
        assertThat(original.cancellationReason).isEqualTo(CancellationReason.WORKSHOP_CLOSURE)
    }

    @Test
    fun `RF63_absentOrLateCancelledExceptionalLeavesTheClosedBookingCancelled`() {
        val absent = Booking(20, 5, 1, LocalDate.of(2026, 11, 20), BookingType.MAKEUP, BookingStatus.ABSENT, null, originalBookingId = originalId)
        val lateCancelled = Booking(
            20, 5, 1, LocalDate.of(2026, 11, 20), BookingType.MAKEUP, BookingStatus.CANCELLED, CancellationReason.STUDENT,
            originalBookingId = originalId, lateCancellation = true,
        )
        for (makeup in listOf(absent, lateCancelled)) {
            val original = closed()

            assertThat(original.applyMakeupResult(makeup)).isFalse()
            assertThat(original.status).isEqualTo(BookingStatus.CANCELLED)
        }
    }

    // ---- who is an exceptional original ----

    @Test
    fun `RF63_onlyAFixedBookingCancelledByAClosureIsExceptional`() {
        assertThat(closed().isExceptionalOriginal).isTrue()
        assertThat(closed(status = BookingStatus.MADE_UP).isExceptionalOriginal).isTrue()
        assertThat(closed(type = BookingType.DROP_IN).isExceptionalOriginal).isFalse()
        assertThat(closed(type = BookingType.MAKEUP).isExceptionalOriginal).isFalse()
        assertThat(closed(reason = CancellationReason.WITHDRAWAL).isExceptionalOriginal).isFalse()
        assertThat(closed(reason = null, status = BookingStatus.ABSENT_RECOVERABLE).isExceptionalOriginal).isFalse()
    }

    // ---- starting a request (CU-07 1a) ----

    @Test
    fun `RF63_canStartARequestForAnAvailableOrExpiredExceptional`() {
        assertThat(canStartMakeupRequest(closed(), emptyList(), at("2026-11-15T10:00"))).isTrue()
        assertThat(canStartMakeupRequest(closed(), listOf(record(BookingStatus.CANCELLED)), at("2026-11-15T10:00"))).isTrue()
    }

    @Test
    fun `RF63_cannotStartARequestForAReservedOrConsumedExceptional`() {
        val now = at("2026-11-15T10:00")

        assertThat(canStartMakeupRequest(closed(), listOf(record(BookingStatus.SCHEDULED)), now)).isFalse()
        assertThat(canStartMakeupRequest(closed(), listOf(record(BookingStatus.ABSENT)), now)).isFalse()
        assertThat(canStartMakeupRequest(closed(status = BookingStatus.MADE_UP), emptyList(), now)).isFalse()
    }

    @Test
    fun `RF63_anAbsenceStillNeedsToBeAFixedAbsentRecoverable`() {
        val now = at("2026-11-15T10:00")
        fun absence(status: BookingStatus, type: BookingType = BookingType.FIXED) = Booking(11, 5, 1, closedLesson, type, status, null)

        assertThat(canStartMakeupRequest(absence(BookingStatus.ABSENT_RECOVERABLE), emptyList(), now)).isTrue()
        assertThat(canStartMakeupRequest(absence(BookingStatus.NOT_RECOVERABLE), emptyList(), now)).isFalse()
        assertThat(canStartMakeupRequest(absence(BookingStatus.ABSENT_RECOVERABLE, BookingType.DROP_IN), emptyList(), now)).isFalse()
    }

    // ---- the window opens on the closure ----

    private fun closure(createdAt: String) = LessonClosure(1, 1, closedLesson, "Feriado", 2, Instant.parse(createdAt))

    @Test
    fun `RF63_theExceptionalWindowOpensOnTheClosureDay`() {
        // 02:00 UTC of the 5th is still the 4th in Buenos Aires.
        val closure = closure("2026-11-05T02:00:00Z")

        assertThat(makeupRequestableFrom(closed(), closure)).isEqualTo(LocalDate.of(2026, 11, 4))
    }

    @Test
    fun `RF63_anAbsenceWindowOpensTheDayAfterTheLesson`() {
        val absence = Booking(11, 5, 1, closedLesson, BookingType.FIXED, BookingStatus.ABSENT_RECOVERABLE, null)

        assertThat(makeupRequestableFrom(absence, null)).isEqualTo(closedLesson.plusDays(1))
    }

    @Test
    fun `RF63_anExceptionalWithoutItsClosureIsAnInconsistency`() {
        assertThatThrownBy { makeupRequestableFrom(closed(), null) }.isInstanceOf(IllegalStateException::class.java)
    }

    // ---- what the screens list ----

    @Test
    fun `RF63_makeupCandidateKindIsExceptionalOnlyForAFixedBookingCancelledByAClosure`() {
        assertThat(makeupCandidateKind(BookingType.FIXED, CancellationReason.WORKSHOP_CLOSURE)).isEqualTo(MakeupCandidateKind.EXCEPTIONAL)
        assertThat(makeupCandidateKind(BookingType.FIXED, null)).isEqualTo(MakeupCandidateKind.ABSENCE)
        assertThat(makeupCandidateKind(BookingType.FIXED, CancellationReason.WITHDRAWAL)).isEqualTo(MakeupCandidateKind.ABSENCE)
        assertThat(makeupCandidateKind(BookingType.DROP_IN, CancellationReason.WORKSHOP_CLOSURE)).isEqualTo(MakeupCandidateKind.ABSENCE)
    }

    @Test
    fun `RF63_canStartARequestForAnExpiredExceptional`() {
        val now = requestDeadline(closedLesson, months).plusDays(1).atTime(10, 0)

        assertThat(canStartMakeupRequest(closed(), emptyList(), now)).isTrue()
    }

    @Test
    fun `RF63_onlyAvailableOrReservedExceptionalsAreCandidates`() {
        fun candidate(makeups: List<MakeupRecord>, now: String = "2026-11-15T10:00") =
            exceptionalCandidateStatus(originalId, BookingStatus.CANCELLED, closedLesson, makeups, false, months, at(now))

        assertThat(candidate(emptyList())).isEqualTo(MakeupEntitlementStatus.AVAILABLE)
        assertThat(candidate(listOf(record(BookingStatus.SCHEDULED)))).isEqualTo(MakeupEntitlementStatus.RESERVED)
        assertThat(candidate(listOf(record(BookingStatus.PRESENT)))).isNull()
        assertThat(candidate(emptyList(), now = "2027-02-11T09:00")).isNull()
    }

    // ---- the deadline the calendar shows ----

    private fun calendarDeadline(
        status: BookingStatus,
        makeups: List<MakeupRecord> = emptyList(),
        now: String = "2026-11-15T10:00",
    ) = visibleRequestDeadline(
        originalId, BookingType.FIXED, CancellationReason.WORKSHOP_CLOSURE, status, closedLesson, makeups, false, months, at(now),
    )

    @Test
    fun `RF63_calendarShowsTheDeadlineOfAnAvailableExceptional`() {
        val deadline = requestDeadline(closedLesson, months)

        assertThat(calendarDeadline(BookingStatus.CANCELLED)).isEqualTo(deadline)
        assertThat(calendarDeadline(BookingStatus.CANCELLED, listOf(record(BookingStatus.SCHEDULED)))).isNull()
        assertThat(calendarDeadline(BookingStatus.CANCELLED, listOf(record(BookingStatus.PRESENT)))).isNull()
        assertThat(calendarDeadline(BookingStatus.CANCELLED, now = "2027-02-11T09:00")).isNull()
        assertThat(calendarDeadline(BookingStatus.MADE_UP)).isNull()
    }

    @Test
    fun `RF13_calendarShowsTheDeadlineOfARecoverableAbsence`() {
        fun deadline(status: BookingStatus) = visibleRequestDeadline(
            11, BookingType.FIXED, null, status, closedLesson, emptyList(), false, months, at("2026-11-15T10:00"),
        )

        assertThat(deadline(BookingStatus.ABSENT_RECOVERABLE)).isEqualTo(requestDeadline(closedLesson, months))
        assertThat(deadline(BookingStatus.NOT_RECOVERABLE)).isNull()
        assertThat(deadline(BookingStatus.PRESENT)).isNull()
    }
}
