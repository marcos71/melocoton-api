package ar.melocoton.students.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate

class ScheduledWithdrawalTest {

    private val effective = LocalDate.of(2026, 12, 1)

    private fun monthly(start: LocalDate = LocalDate.of(2026, 9, 15), slot: Long? = 3, scheduled: LocalDate? = effective) =
        Student(1, EnrollmentType.MONTHLY, fixedSlotId = slot, monthlyStartDate = start, withdrawalEffectiveDate = scheduled)

    @Test
    fun `DI187_paidMonthlyStudentWithdrawsOnFirstOfNextMonth`() {
        assertThat(withdrawalEffectiveDate(EnrollmentType.MONTHLY, true, LocalDate.of(2026, 11, 19))).isEqualTo(LocalDate.of(2026, 12, 1))
        assertThat(withdrawalEffectiveDate(EnrollmentType.MONTHLY, true, LocalDate.of(2026, 12, 31))).isEqualTo(LocalDate.of(2027, 1, 1))
        assertThat(withdrawalEffectiveDate(EnrollmentType.MONTHLY, true, LocalDate.of(2026, 12, 1))).isEqualTo(LocalDate.of(2027, 1, 1))
    }

    @Test
    fun `DI187_unpaidMonthIsImmediate`() {
        assertThat(withdrawalEffectiveDate(EnrollmentType.MONTHLY, false, LocalDate.of(2026, 11, 19))).isNull()
    }

    @Test
    fun `DI187_dropInIsImmediate`() {
        assertThat(withdrawalEffectiveDate(EnrollmentType.DROP_IN, true, LocalDate.of(2026, 11, 19))).isNull()
    }

    @Test
    fun `DI187_lastLessonDateIsTheDayBeforeTheEffectiveDate`() {
        assertThat(lastLessonDate(effective)).isEqualTo(LocalDate.of(2026, 11, 30))
        assertThat(lastLessonDate(null)).isNull()
        assertThat(monthly().lastLessonDate).isEqualTo(LocalDate.of(2026, 11, 30))
    }

    @Test
    fun `DI187_scheduleKeepsTheStudentActiveWithTheSlot`() {
        val student = monthly(scheduled = null)

        student.scheduleWithdrawal(effective)

        assertThat(student.active).isTrue()
        assertThat(student.fixedSlotId).isEqualTo(3)
        assertThat(student.withdrawalEffectiveDate).isEqualTo(effective)
    }

    @Test
    fun `DI187_applyClosesSpanOnLastDayOfPaidMonth`() {
        val student = monthly()

        val span = student.applyScheduledWithdrawal(effective)

        assertThat(span).isEqualTo(ClosedMonthlySpan(LocalDate.of(2026, 9, 15), LocalDate.of(2026, 11, 30)))
        assertThat(student.active).isFalse()
        assertThat(student.fixedSlotId).isNull()
        assertThat(student.withdrawalEffectiveDate).isNull()
    }

    @Test
    fun `RN21_lateJobClosesSameSpan`() {
        val onTime = monthly()
        val late = monthly()
        val lateDay = LocalDate.of(2026, 12, 4)

        assertThat(onTime.isWithdrawalDue(effective)).isTrue()
        assertThat(late.isWithdrawalDue(lateDay)).isTrue()
        assertThat(late.applyScheduledWithdrawal(lateDay)).isEqualTo(onTime.applyScheduledWithdrawal(effective))
    }

    @Test
    fun `DI187_isNotDueBeforeTheDateOrWithoutSchedule`() {
        assertThat(monthly().isWithdrawalDue(LocalDate.of(2026, 11, 30))).isFalse()
        assertThat(monthly(scheduled = null).isWithdrawalDue(LocalDate.of(2027, 1, 1))).isFalse()
    }

    @Test
    fun `DI187_scheduledStudentCannotChangeEnrollmentType`() {
        assertThatThrownBy { monthly().changeEnrollmentType(EnrollmentType.DROP_IN, LocalDate.of(2026, 11, 19)) }
            .isInstanceOf(WithdrawalScheduled::class.java)
    }

    @Test
    fun `DI187_scheduledStudentCannotGetFixedSlot`() {
        assertThatThrownBy { monthly().assignFixedSlot(9) }.isInstanceOf(WithdrawalScheduled::class.java)
    }

    @Test
    fun `DI187_scheduledStudentCannotRequestWithdrawal`() {
        assertThatThrownBy { monthly().requireCanRequestWithdrawal() }.isInstanceOf(WithdrawalScheduled::class.java)
        assertThat(monthly().canRequestWithdrawal()).isFalse()
    }

    @Test
    fun `DI187_scheduledStudentCannotBeWithdrawnAgain`() {
        assertThatThrownBy { monthly().withdraw(LocalDate.of(2026, 11, 19)) }.isInstanceOf(WithdrawalScheduled::class.java)
        assertThatThrownBy { monthly().scheduleWithdrawal(effective) }.isInstanceOf(WithdrawalScheduled::class.java)
    }

    @Test
    fun `DI187_theErrorHasTheDateInItsMessageAndIsAConflict`() {
        assertThatThrownBy { monthly().withdraw(LocalDate.of(2026, 11, 19)) }.isInstanceOfSatisfying(WithdrawalScheduled::class.java) {
            assertThat(it.code).isEqualTo("withdrawal_scheduled")
            assertThat(it.message).isEqualTo("El alumno tiene una baja programada para el 1/12/2026.")
        }
    }

    @Test
    fun `DI191_releasingTheSlotAppliesScheduledWithdrawal`() {
        val student = monthly()
        val today = LocalDate.of(2026, 11, 19)

        val release = student.releaseFixedSlot(today)

        assertThat(release).isEqualTo(FixedSlotRelease.Withdrawn(ClosedMonthlySpan(LocalDate.of(2026, 9, 15), today.minusDays(1))))
        assertThat(student.active).isFalse()
        assertThat(student.fixedSlotId).isNull()
        assertThat(student.withdrawalEffectiveDate).isNull()
    }

    @Test
    fun `DI191_releasingTheSlotAfterEffectiveDateClosesSpanBeforeIt`() {
        val student = monthly()

        val release = student.releaseFixedSlot(LocalDate.of(2026, 12, 4))

        assertThat(release).isEqualTo(FixedSlotRelease.Withdrawn(ClosedMonthlySpan(LocalDate.of(2026, 9, 15), effective.minusDays(1))))
    }

    @Test
    fun `D26_releasingTheSlotWithoutScheduleKeepsStudentMonthly`() {
        val student = monthly(scheduled = null)

        val release = student.releaseFixedSlot(LocalDate.of(2026, 11, 19))

        assertThat(release).isEqualTo(FixedSlotRelease.SlotOnly)
        assertThat(student.active).isTrue()
        assertThat(student.fixedSlotId).isNull()
        assertThat(student.enrollmentType).isEqualTo(EnrollmentType.MONTHLY)
    }

    @Test
    fun `DI187_cancelScheduleBeforeEffectiveDateClearsIt`() {
        val student = monthly()

        student.cancelScheduledWithdrawal(LocalDate.of(2026, 11, 30))

        assertThat(student.withdrawalEffectiveDate).isNull()
        assertThat(student.active).isTrue()
    }

    @Test
    fun `DI187_RN21_cancelScheduleOnEffectiveDateThrows`() {
        listOf(effective, LocalDate.of(2026, 12, 4)).forEach { today ->
            val student = monthly()

            assertThatThrownBy { student.cancelScheduledWithdrawal(today) }.isInstanceOf(WithdrawalNotScheduled::class.java)

            assertThat(student.withdrawalEffectiveDate).isEqualTo(effective)
            assertThat(student.active).isTrue()
        }
    }

    @Test
    fun `DI187_cancelScheduleWithoutScheduleIsStatusConflict`() {
        assertThatThrownBy { monthly(scheduled = null).cancelScheduledWithdrawal(LocalDate.of(2026, 11, 19)) }
            .isInstanceOfSatisfying(WithdrawalNotScheduled::class.java) {
                assertThat(it.code).isEqualTo("status_conflict")
            }
    }
}
