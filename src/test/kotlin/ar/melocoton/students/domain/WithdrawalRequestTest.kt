package ar.melocoton.students.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class WithdrawalRequestTest {

    private val at = Instant.parse("2026-11-19T15:00:00Z")

    private fun request(status: WithdrawalRequestStatus = WithdrawalRequestStatus.PENDING, studentId: Long = 7) = WithdrawalRequest(
        id = 1, studentId = studentId, status = status, reason = null, createdBy = studentId, createdAt = at,
        closeReason = null, resolvedBy = null, resolvedAt = null,
    )

    @Test
    fun `RF20_applyAndCancelNeedPending`() {
        val applied = request().also { it.apply(by = 2, at = at) }
        assertThat(applied.status).isEqualTo(WithdrawalRequestStatus.APPLIED)
        assertThat(applied.closeReason).isNull()
        assertThat(applied.resolvedBy).isEqualTo(2)

        val cancelled = request().also { it.cancel(by = 7, at = at) }
        assertThat(cancelled.status).isEqualTo(WithdrawalRequestStatus.CANCELLED)
        assertThat(cancelled.closeReason).isEqualTo(WithdrawalCloseReason.CANCELLATION)
        assertThat(cancelled.resolvedAt).isEqualTo(at)

        assertThatThrownBy { applied.cancel(by = 7, at = at) }.isInstanceOf(WithdrawalRequestStatusConflict::class.java)
        assertThatThrownBy { cancelled.apply(by = 2, at = at) }.isInstanceOf(WithdrawalRequestStatusConflict::class.java)
    }

    private val today = java.time.LocalDate.parse("2026-11-19")
    private val dropIn = Student(7, EnrollmentType.DROP_IN, fixedSlotId = null, monthlyStartDate = null)
    private val monthlyWithoutSlot = Student(7, EnrollmentType.MONTHLY, fixedSlotId = null, monthlyStartDate = today)
    private val monthlyWithSlot = Student(7, EnrollmentType.MONTHLY, fixedSlotId = 3, monthlyStartDate = today)

    @Test
    fun `DI190_closesWhenStudentCanNoLongerRequest`() {
        listOf(dropIn to WithdrawalCloseReason.ENROLLMENT_CHANGE, monthlyWithoutSlot to WithdrawalCloseReason.SLOT_DEACTIVATED)
            .forEach { (student, reason) ->
                val request = request()

                assertThat(request.closeIfNoLongerRequestable(student, reason, at)).isTrue()

                assertThat(request.status).isEqualTo(WithdrawalRequestStatus.CANCELLED)
                assertThat(request.closeReason).isEqualTo(reason)
                assertThat(request.resolvedBy).isNull()
                assertThat(request.resolvedAt).isEqualTo(at)
            }
    }

    @Test
    fun `DI190_staysPendingWhileStudentCanStillRequest`() {
        val request = request()

        assertThat(request.closeIfNoLongerRequestable(monthlyWithSlot, WithdrawalCloseReason.SLOT_DEACTIVATED, at)).isFalse()

        assertThat(request.status).isEqualTo(WithdrawalRequestStatus.PENDING)
        assertThat(request.closeReason).isNull()
        assertThat(request.resolvedAt).isNull()
    }

    @Test
    fun `DI190_nonPendingRequestIsRejected`() {
        listOf(WithdrawalRequestStatus.APPLIED, WithdrawalRequestStatus.CANCELLED).forEach { status ->
            val request = request(status)

            assertThatThrownBy { request.closeIfNoLongerRequestable(dropIn, WithdrawalCloseReason.ENROLLMENT_CHANGE, at) }
                .isInstanceOf(WithdrawalRequestStatusConflict::class.java)
            assertThat(request.status).isEqualTo(status)
            assertThat(request.closeReason).isNull()
        }
    }

    @Test
    fun `DI190_onlyWorkshopReasonsAreAccepted`() {
        assertThatThrownBy { request().closeIfNoLongerRequestable(dropIn, WithdrawalCloseReason.CANCELLATION, at) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `RF20_anotherStudentsRequestIsNotFound`() {
        assertThatThrownBy { request(studentId = 7).requireOwnedBy(8) }.isInstanceOfSatisfying(WithdrawalRequestNotFound::class.java) {
            assertThat(it.code).isEqualTo("not_found")
        }
        request(studentId = 7).requireOwnedBy(7)
    }

    @Test
    fun `RF20_reasonLongerThan500IsRejected`() {
        assertThat(normalizedWithdrawalReason("a".repeat(MAX_WITHDRAWAL_REASON_LENGTH))).hasSize(MAX_WITHDRAWAL_REASON_LENGTH)
        assertThatThrownBy { normalizedWithdrawalReason("a".repeat(MAX_WITHDRAWAL_REASON_LENGTH + 1)) }
            .isInstanceOf(InvalidWithdrawalReason::class.java)
    }

    @Test
    fun `RF20_reasonIsTrimmedAndBlankBecomesNull`() {
        assertThat(normalizedWithdrawalReason("  me mudo ")).isEqualTo("me mudo")
        assertThat(normalizedWithdrawalReason("   ")).isNull()
        assertThat(normalizedWithdrawalReason(null)).isNull()
    }
}
