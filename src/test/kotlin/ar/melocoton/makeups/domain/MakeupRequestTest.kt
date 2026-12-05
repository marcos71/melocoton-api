package ar.melocoton.makeups.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

class MakeupRequestTest {

    private val teacher = 2L
    private val at = Instant.parse("2026-11-10T13:00:00Z")
    private val issuedAt = LocalDateTime.of(2026, 11, 10, 10, 0)
    private val targetStart = LocalDateTime.of(2026, 11, 12, 18, 0)

    private fun request(
        status: MakeupRequestStatus = MakeupRequestStatus.PENDING,
        studentId: Long = 5,
        proposedStart: LocalDateTime? = null,
        expiresAt: LocalDateTime? = null,
    ) = MakeupRequest(
        id = 1, studentId = studentId, originalBookingId = 10, targetSlotId = 7,
        targetDate = targetStart.toLocalDate(), targetStartsAt = targetStart, status = status, closeReason = null,
        reason = null, createdBy = studentId, createdAt = at, resolvedBy = null, resolvedAt = null,
        proposedSlotId = proposedStart?.let { 8 }, proposedDate = proposedStart?.toLocalDate(),
        proposedStartsAt = proposedStart, expiresAt = expiresAt, makeupBookingId = null,
    )

    private fun counterProposed(proposedStart: LocalDateTime = LocalDateTime.of(2026, 11, 11, 18, 0)) =
        request().also { it.counterPropose(8, proposedStart.toLocalDate(), proposedStart, 24, teacher, at, issuedAt) }

    @Test
    fun `CP09_counterProposalExpiresAfter24Hours`() {
        val request = request().also {
            val start = LocalDateTime.of(2026, 11, 11, 18, 0)
            it.counterPropose(8, start.toLocalDate(), start, 24, teacher, at, issuedAt)
        }
        val read = LocalDateTime.of(2026, 11, 11, 10, 1)

        assertThat(request.effectiveStatus(read)).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(request.effectiveCloseReason(read)).isEqualTo(RequestCloseReason.EXPIRED)
    }

    @Test
    fun `CP09_counterProposalExpiresAtTheProposedLessonStart`() {
        val request = counterProposed(LocalDateTime.of(2026, 11, 10, 18, 0))
        val read = LocalDateTime.of(2026, 11, 10, 18, 1)

        assertThat(request.effectiveStatus(read)).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(request.effectiveCloseReason(read)).isEqualTo(RequestCloseReason.EXPIRED)
    }

    @Test
    fun `RF48_counterProposalExpiryIsTheEarlierOfTtlAndStart`() {
        val far = counterProposed(LocalDateTime.of(2026, 11, 20, 18, 0))
        val near = counterProposed(LocalDateTime.of(2026, 11, 10, 18, 0))

        assertThat(far.expiresAt).isEqualTo(LocalDateTime.of(2026, 11, 11, 10, 0))
        assertThat(near.expiresAt).isEqualTo(LocalDateTime.of(2026, 11, 10, 18, 0))
    }

    @Test
    fun `CP11_pendingExpiresAtTheRequestedLessonStart`() {
        val request = request()

        assertThat(request.effectiveStatus(targetStart.minusMinutes(1))).isEqualTo(MakeupRequestStatus.PENDING)
        assertThat(request.effectiveStatus(targetStart)).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(request.effectiveCloseReason(targetStart)).isEqualTo(RequestCloseReason.EXPIRED)
        assertThat(request.isOpen(targetStart)).isFalse()
    }

    @Test
    fun `CP11_expireIfDuePersistsTheExpiryOnlyOnce`() {
        val request = request()

        assertThat(request.expireIfDue(issuedAt, at)).isFalse()
        assertThat(request.expireIfDue(targetStart, at)).isTrue()
        assertThat(request.status).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(request.closeReason).isEqualTo(RequestCloseReason.EXPIRED)
        assertThat(request.expireIfDue(targetStart, at)).isFalse()
    }

    @Test
    fun `RF16_approveClosesAPendingRequest`() {
        val request = request().also { it.approve(teacher, at, issuedAt) }

        assertThat(request.status).isEqualTo(MakeupRequestStatus.APPROVED)
        assertThat(request.resolvedBy).isEqualTo(teacher)
    }

    @Test
    fun `RF16_anExpiredRequestCannotBeApproved`() {
        assertThatThrownBy { request().approve(teacher, at, targetStart) }
            .isInstanceOf(MakeupRequestStatusConflict::class.java).hasMessageContaining("venció")
    }

    @Test
    fun `RF16_aCounterProposedRequestCannotBeApproved`() {
        assertThatThrownBy { counterProposed().approve(teacher, at, issuedAt) }
            .isInstanceOf(MakeupRequestStatusConflict::class.java).hasMessageContaining("alumno")
    }

    @Test
    fun `RF16_rejectStoresTheTrimmedReason`() {
        val request = request().also { it.reject("  No hay lugar  ", teacher, at, issuedAt) }

        assertThat(request.status).isEqualTo(MakeupRequestStatus.REJECTED)
        assertThat(request.closeReason).isEqualTo(RequestCloseReason.REJECTION)
        assertThat(request.reason).isEqualTo("No hay lugar")
    }

    @Test
    fun `RF16_rejectNeedsAReason`() {
        assertThatThrownBy { request().reject("   ", teacher, at, issuedAt) }
            .isInstanceOf(InvalidRejectionReason::class.java)
        assertThatThrownBy { request().reject("x".repeat(501), teacher, at, issuedAt) }
            .isInstanceOf(InvalidRejectionReason::class.java)
        assertThat(request().also { it.reject("x".repeat(500), teacher, at, issuedAt) }.status)
            .isEqualTo(MakeupRequestStatus.REJECTED)
    }

    @Test
    fun `DI142_acceptingAValidLessonApproves`() {
        val request = counterProposed()

        val approved = request.accept(lessonValid = true, by = 5, at = at, now = issuedAt)

        assertThat(approved).isTrue()
        assertThat(request.status).isEqualTo(MakeupRequestStatus.APPROVED)
    }

    @Test
    fun `DI142_acceptingAnInvalidLessonCancelsAsTargetUnavailable`() {
        val request = counterProposed()

        val approved = request.accept(lessonValid = false, by = 5, at = at, now = issuedAt)

        assertThat(approved).isFalse()
        assertThat(request.status).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(request.closeReason).isEqualTo(RequestCloseReason.TARGET_UNAVAILABLE)
    }

    @Test
    fun `DI142_acceptingARequestThatIsNotCounterProposedIsAStatusConflict`() {
        assertThatThrownBy { request().accept(true, 5, at, issuedAt) }
            .isInstanceOf(MakeupRequestStatusConflict::class.java)
    }

    @Test
    fun `RF44_expiredCounterProposalCannotBeAccepted`() {
        val request = counterProposed()
        val late = LocalDateTime.of(2026, 11, 11, 10, 1)

        assertThatThrownBy { request.accept(true, 5, at, late) }.isInstanceOf(CounterProposalExpired::class.java)
        assertThatThrownBy { request.rejectCounterProposal(5, at, late) }
            .isInstanceOf(CounterProposalExpired::class.java)
    }

    @Test
    fun `RF44_studentRejectsACounterProposal`() {
        val request = counterProposed().also { it.rejectCounterProposal(5, at, issuedAt) }

        assertThat(request.status).isEqualTo(MakeupRequestStatus.REJECTED)
        assertThat(request.closeReason).isEqualTo(RequestCloseReason.REJECTION)
    }

    @Test
    fun `DI144_anotherStudentCannotAnswer`() {
        val error = org.junit.jupiter.api.assertThrows<RequestNotOwned> { counterProposed().requireOwnedBy(6) }

        assertThat(error.code).isEqualTo("request_not_owned")
        counterProposed().requireOwnedBy(5)
    }

    @Test
    fun `RF47_onlyAPendingRequestCanBeCancelled`() {
        val pending = request().also { it.cancel(5, at, issuedAt) }

        assertThat(pending.status).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(pending.closeReason).isEqualTo(RequestCloseReason.CANCELLATION)
        assertThatThrownBy { counterProposed().cancel(5, at, issuedAt) }
            .isInstanceOf(MakeupRequestStatusConflict::class.java)
        assertThatThrownBy { request(MakeupRequestStatus.APPROVED).cancel(5, at, issuedAt) }
            .isInstanceOf(MakeupRequestStatusConflict::class.java).hasMessageContaining("resuelta")
    }

    @Test
    fun `RF47_closingBecauseTheBookingWasCancelledOnlyAppliesToApproved`() {
        val approved = request(MakeupRequestStatus.APPROVED).also { it.closeBecauseBookingCancelled(at) }

        assertThat(approved.status).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(approved.closeReason).isEqualTo(RequestCloseReason.BOOKING_CANCELLED)
        assertThatThrownBy { request().closeBecauseBookingCancelled(at) }
            .isInstanceOf(MakeupRequestStatusConflict::class.java)
    }

    @Test
    fun `RF16_attachMakeupBookingOnlyWhenApproved`() {
        val approved = request(MakeupRequestStatus.APPROVED).also { it.attachMakeupBooking(99) }

        assertThat(approved.makeupBookingId).isEqualTo(99)
        assertThatThrownBy { request().attachMakeupBooking(99) }
            .isInstanceOf(MakeupRequestStatusConflict::class.java)
    }

    @Test
    fun `RN19_lessonToBookIsTheTargetWhilePendingAndTheProposalWhenCounterProposed`() {
        val pending = request()
        val proposed = counterProposed()

        assertThat(pending.lessonToBook).isEqualTo(LessonToBook(7, LocalDate.of(2026, 11, 12), targetStart))
        assertThat(proposed.lessonToBook)
            .isEqualTo(LessonToBook(8, LocalDate.of(2026, 11, 11), LocalDateTime.of(2026, 11, 11, 18, 0)))
    }

    // ---- the workshop closes an open request (iteration 7a) ----

    @Test
    fun `RF22_closeForClosesAnOpenRequestAsCancelledWithTheReason`() {
        val request = request()

        val closed = request.closeFor(RequestCloseReason.WITHDRAWAL, at, issuedAt)

        assertThat(closed).isEqualTo(RequestCloseOutcome.CLOSED)
        assertThat(request.status).isEqualTo(MakeupRequestStatus.CANCELLED)
        assertThat(request.closeReason).isEqualTo(RequestCloseReason.WITHDRAWAL)
        assertThat(request.resolvedBy).isNull()
    }

    @Test
    fun `RF22_closeForPersistsExpiryWhenDue`() {
        val request = request()

        val closed = request.closeFor(RequestCloseReason.WITHDRAWAL, at, targetStart.plusMinutes(1))

        assertThat(closed).isEqualTo(RequestCloseOutcome.EXPIRED)
        assertThat(request.closeReason).isEqualTo(RequestCloseReason.EXPIRED)
    }

    @Test
    fun `RF22_closeForLeavesAClosedRequestAlone`() {
        val request = request(status = MakeupRequestStatus.APPROVED)

        assertThat(request.closeFor(RequestCloseReason.WITHDRAWAL, at, issuedAt)).isEqualTo(RequestCloseOutcome.NOT_OPEN)
        assertThat(request.status).isEqualTo(MakeupRequestStatus.APPROVED)
    }

    @Test
    fun `RF06_counterProposalTargetsTheProposedSlot`() {
        val pending = request()
        val proposed = counterProposed()

        assertThat(pending.targets(7)).isTrue()
        assertThat(pending.targets(8)).isFalse()
        assertThat(proposed.targets(8)).isTrue()
        assertThat(proposed.targets(7)).isFalse()
    }
}
