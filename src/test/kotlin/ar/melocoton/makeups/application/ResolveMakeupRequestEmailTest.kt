package ar.melocoton.makeups.application

import ar.melocoton.auth.application.port.UserAccountRepository
import ar.melocoton.auth.domain.UserAccount
import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.MakeupCandidateKind
import ar.melocoton.makeups.application.port.CounterProposalNotice
import ar.melocoton.makeups.application.port.CounterProposalSender
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.makeups.application.port.MakeupRequestRepository
import ar.melocoton.makeups.application.port.MakeupRequestRow
import ar.melocoton.makeups.domain.InvalidTarget
import ar.melocoton.makeups.domain.MakeupRequest
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.settings.domain.Settings
import ar.melocoton.shared.application.port.AfterCommit
import ar.melocoton.shared.domain.Role
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.slots.domain.Slot
import ar.melocoton.students.application.port.StudentRepository
import ar.melocoton.students.domain.EnrollmentType
import ar.melocoton.students.domain.Student
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

/** The counter-proposal email of CU-08 (RF-57), with every port mocked. The clock is Thursday 2026-11-19, 12:00 in Buenos Aires. */
class ResolveMakeupRequestEmailTest {

    private val instant = Instant.parse("2026-11-19T15:00:00Z")
    private val friday = LocalDate.of(2026, 11, 27)
    private val requests = mockk<MakeupRequestRepository>(relaxUnitFun = true)
    private val queries = mockk<MakeupRequestQueries>()
    private val slots = mockk<SlotRepository>()
    private val bookings = mockk<BookingRepository>()
    private val closures = mockk<LessonClosureRepository> { every { exists(any(), any()) } returns false }
    private val accounts = mockk<UserAccountRepository>()
    private val settings = mockk<SettingsRepository>()
    private val sender = mockk<CounterProposalSender>(relaxUnitFun = true)
    private val afterCommit = mockk<AfterCommit>()
    private val students = mockk<StudentRepository>()
    private val useCase = ResolveMakeupRequest(
        students, slots, bookings, closures, requests, queries, accounts, settings, StudentBusyDates(bookings, slots, closures), sender,
        afterCommit, Clock.fixed(instant, ZoneOffset.UTC),
    )

    private val request = MakeupRequest(
        id = 5, studentId = 9, originalBookingId = 3, targetSlotId = 2,
        targetDate = LocalDate.of(2026, 11, 24), targetStartsAt = LocalDateTime.of(2026, 11, 24, 18, 0),
        status = MakeupRequestStatus.PENDING, closeReason = null, reason = null, createdBy = 9, createdAt = instant,
        resolvedBy = null, resolvedAt = null, proposedSlotId = null, proposedDate = null, proposedStartsAt = null,
        expiresAt = null, makeupBookingId = null,
    )

    init {
        every { requests.findById(5) } returns request
        every { requests.lockById(5) } returns request
        every { students.lockById(9) } returns Student(9, EnrollmentType.MONTHLY, null, LocalDate.of(2026, 1, 1))
        every { slots.findById(7) } returns Slot(7, DayOfWeek.FRIDAY, LocalTime.of(18, 0), LocalTime.of(20, 0), true)
        every { settings.get() } returns Settings(60, 10, 2, 48)
        every { bookings.occupancyOn(7, friday) } returns 3
        every { bookings.activeLessonDates(9, friday, friday) } returns emptySet()
        every { queries.findDetail(5) } returns MakeupRequestRow(
            request, "Ana", LocalDate.of(2026, 10, 29), LocalTime.of(18, 0), LocalTime.of(20, 0), LocalTime.of(20, 0),
            MakeupCandidateKind.ABSENCE,
        )
        every { accounts.findById(9) } returns UserAccount(
            id = 9, name = "Ana", email = "ana@test.local", phone = "1100000000", role = Role.STUDENT,
            passwordHash = null, active = true, failedLoginAttempts = 0, lockedUntil = null, sessionsValidFrom = instant,
        )
    }

    @Test
    fun `RF57_counterProposalSendsOneEmailAfterCommit`() {
        val action = slot<() -> Unit>()
        every { afterCommit.run(capture(action)) } returns Unit

        useCase.counterPropose(5, 7, friday, actorId = 1)

        verify(exactly = 0) { sender.send(any()) }
        action.captured.invoke()
        verify(exactly = 1) {
            sender.send(CounterProposalNotice("ana@test.local", "Ana", friday, LocalTime.of(18, 0), LocalDateTime.of(2026, 11, 21, 12, 0)))
        }
    }

    @Test
    fun `RF57_aFailedEmailKeepsTheCounterProposal`() {
        every { afterCommit.run(any()) } answers { firstArg<() -> Unit>().invoke() }
        every { sender.send(any()) } throws IllegalStateException("smtp down")

        useCase.counterPropose(5, 7, friday, actorId = 1)

        verify(exactly = 1) { requests.save(request) }
        assertThat(request.status).isEqualTo(MakeupRequestStatus.COUNTER_PROPOSED)
    }

    @Test
    fun `DI165_aCollisionWithTheStudentsDayIsInvalidTargetAndSendsNoEmail`() {
        val nextFriday = friday.plusWeeks(1)
        every { bookings.occupancyOn(7, nextFriday) } returns 0
        every { bookings.activeLessonDates(9, nextFriday, nextFriday) } returns setOf(nextFriday)

        assertThatThrownBy { useCase.counterPropose(5, 7, nextFriday, actorId = 1) }.isInstanceOf(InvalidTarget::class.java)

        verify(exactly = 0) { afterCommit.run(any()) }
        verify(exactly = 0) { sender.send(any()) }
    }
}
