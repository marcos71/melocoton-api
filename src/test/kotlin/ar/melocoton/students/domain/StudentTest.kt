package ar.melocoton.students.domain

import ar.melocoton.shared.domain.BusinessErrorKind
import ar.melocoton.shared.domain.PersonName
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.LocalDate

class StudentTest {

    private val today = LocalDate.of(2026, 11, 19)

    private fun new(
        name: String = "Lucía",
        email: String = "lucia@test.local",
        phone: String = "1155550000",
        type: EnrollmentType = EnrollmentType.MONTHLY,
        start: LocalDate? = null,
    ) = NewStudent.create(name, email, phone, type, start, today)

    // ---- NewStudent ----

    @Test
    fun `RF04_aMonthlyStudentWithoutStartDateStartsToday`() {
        val student = new(type = EnrollmentType.MONTHLY, start = null)

        assertThat(student.monthlyStartDate).isEqualTo(today)
        assertThat(student.enrollmentType).isEqualTo(EnrollmentType.MONTHLY)
    }

    @Test
    fun `RF04_aMonthlyStudentKeepsTheStartDateItGets`() {
        assertThat(new(start = LocalDate.of(2026, 12, 1)).monthlyStartDate).isEqualTo(LocalDate.of(2026, 12, 1))
    }

    @Test
    fun `DI58_theMonthlyStartDateMayBeTheFirstDayOfTheCurrentMonthOrOneMonthAfterToday`() {
        assertThat(new(start = LocalDate.of(2026, 11, 1)).monthlyStartDate).isEqualTo(LocalDate.of(2026, 11, 1))
        assertThat(new(start = LocalDate.of(2026, 12, 19)).monthlyStartDate).isEqualTo(LocalDate.of(2026, 12, 19))
    }

    @Test
    fun `DI58_aMonthlyStartDateBeforeTheCurrentMonthOrAfterOneMonthFromTodayIsInvalid`() {
        listOf(LocalDate.of(2026, 10, 31), LocalDate.of(2026, 12, 20)).forEach { start ->
            assertThatThrownBy { new(start = start) }.isInstanceOfSatisfying(InvalidMonthlyStartDate::class.java) {
                assertThat(it.code).isEqualTo("invalid_monthly_start_date")
                assertThat(it.kind).isEqualTo(BusinessErrorKind.INVALID)
                assertThat(it.message).isEqualTo("La fecha de ingreso tiene que estar entre el 1/11/2026 y el 19/12/2026.")
            }
        }
    }

    @Test
    fun `DI58_oneMonthAfterTheEndOfAShortMonthIsClampedToItsLastDay`() {
        val jan31 = LocalDate.of(2027, 1, 31)

        assertThat(NewStudent.create("Lucía", "l@test.local", "1", EnrollmentType.MONTHLY, LocalDate.of(2027, 2, 28), jan31).monthlyStartDate)
            .isEqualTo(LocalDate.of(2027, 2, 28))
        assertThatThrownBy { NewStudent.create("Lucía", "l@test.local", "1", EnrollmentType.MONTHLY, LocalDate.of(2027, 3, 1), jan31) }
            .isInstanceOf(InvalidMonthlyStartDate::class.java)
    }

    @Test
    fun `RF05_aDropInStudentHasNoStartDate`() {
        assertThat(new(type = EnrollmentType.DROP_IN).monthlyStartDate).isNull()
    }

    @Test
    fun `RF05_aDropInStudentWithAStartDateIsInvalid`() {
        assertThatThrownBy { new(type = EnrollmentType.DROP_IN, start = today) }
            .isInstanceOfSatisfying(InvalidStudent::class.java) {
                assertThat(it.code).isEqualTo("validation_error")
                assertThat(it.kind).isEqualTo(BusinessErrorKind.INVALID)
            }
    }

    @Test
    fun `RF04_theTextFieldsAreTrimmed`() {
        val student = new(name = "  Lucía ", email = " lucia@test.local ", phone = " 1155550000 ")

        assertThat(student.name).isEqualTo("Lucía")
        assertThat(student.email).isEqualTo("lucia@test.local")
        assertThat(student.phone).isEqualTo("1155550000")
    }

    @Test
    fun `RF04_aBlankNameEmailOrPhoneIsInvalid`() {
        assertThatThrownBy { new(name = "  ") }.isInstanceOf(InvalidStudent::class.java)
        assertThatThrownBy { new(email = "") }.isInstanceOf(InvalidStudent::class.java)
        assertThatThrownBy { new(phone = " ") }.isInstanceOf(InvalidStudent::class.java)
    }

    @Test
    fun `RF04_aNameOfUpTo80CharactersIsValidAndOneLongerIsNot`() {
        val max = "a".repeat(PersonName.MAX_LENGTH)

        assertThat(new(name = max).name).isEqualTo(max)
        assertThat(new(name = " $max ").name).isEqualTo(max)
        assertThatThrownBy { new(name = max + "a") }.isInstanceOfSatisfying(InvalidStudent::class.java) {
            assertThat(it.message).isEqualTo("El nombre puede tener hasta 80 caracteres.")
            assertThat(it.code).isEqualTo("validation_error")
            assertThat(it.kind).isEqualTo(BusinessErrorKind.INVALID)
        }
    }

    @Test
    fun `DI46_aChangedNameOfUpTo80CharactersIsValidAndOneLongerIsNot`() {
        val max = "a".repeat(PersonName.MAX_LENGTH)

        assertThat(StudentChange(max, null).name).isEqualTo(max)
        assertThatThrownBy { StudentChange(max + "a", null) }.isInstanceOfSatisfying(InvalidStudent::class.java) {
            assertThat(it.message).isEqualTo("El nombre puede tener hasta 80 caracteres.")
        }
    }

    @Test
    fun `RF04_theStudentPartHasNoFixedSlot`() {
        val student = new().toStudent(userId = 7)

        assertThat(student.userId).isEqualTo(7)
        assertThat(student.fixedSlotId).isNull()
        assertThat(student.monthlyStartDate).isEqualTo(today)
    }

    // ---- Student invariants (the schema CHECKs) ----

    @Test
    fun `RF04_aMonthlyStudentWithoutStartDateCannotBeBuilt`() {
        assertThatThrownBy { Student(1, EnrollmentType.MONTHLY, fixedSlotId = null, monthlyStartDate = null) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `RF05_aDropInStudentWithStartDateOrFixedSlotCannotBeBuilt`() {
        assertThatThrownBy { Student(1, EnrollmentType.DROP_IN, fixedSlotId = null, monthlyStartDate = today) }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { Student(1, EnrollmentType.DROP_IN, fixedSlotId = 3, monthlyStartDate = null) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `RF04_aMonthlyStudentMayHaveAFixedSlot`() {
        assertThat(Student(1, EnrollmentType.MONTHLY, fixedSlotId = 3, monthlyStartDate = today).fixedSlotId).isEqualTo(3)
    }

    // ---- StudentChange ----

    @Test
    fun `RF04_aChangeWithNothingInItIsInvalid`() {
        assertThatThrownBy { StudentChange(null, null) }.isInstanceOf(InvalidStudent::class.java)
    }

    @Test
    fun `RF04_aChangeTrimsAndRejectsBlankValues`() {
        val change = StudentChange(" Lucía G. ", null)

        assertThat(change.name).isEqualTo("Lucía G.")
        assertThat(change.phone).isNull()
        assertThatThrownBy { StudentChange("  ", null) }.isInstanceOf(InvalidStudent::class.java)
        assertThatThrownBy { StudentChange(null, "") }.isInstanceOf(InvalidStudent::class.java)
    }

    @Test
    fun `RF04_aChangeMayCarryOnlyThePhone`() {
        val change = StudentChange(null, "1166667777")

        assertThat(change.name).isNull()
        assertThat(change.phone).isEqualTo("1166667777")
    }

    @Test
    fun `RF24_anInactiveStudentCannotOwnANewPiece`() {
        val inactive = Student(1, EnrollmentType.DROP_IN, null, null, active = false)

        assertThatThrownBy { inactive.requireActive() }.isInstanceOf(StudentInactive::class.java)
        Student(2, EnrollmentType.DROP_IN, null, null).requireActive()
    }

    @Test
    fun `DI147_onlyAMonthlyStudentHasAMakeupEntitlement`() {
        assertThat(hasMakeupEntitlement(EnrollmentType.MONTHLY)).isTrue()
        assertThat(hasMakeupEntitlement(EnrollmentType.DROP_IN)).isFalse()
    }

    // ---- Withdrawal, reactivation and enrollment change (iteration 7a) ----

    private fun monthly(start: LocalDate = LocalDate.of(2026, 9, 1), slot: Long? = 3, active: Boolean = true) =
        Student(1, EnrollmentType.MONTHLY, fixedSlotId = slot, monthlyStartDate = start, active = active)

    private fun dropIn(active: Boolean = true) =
        Student(1, EnrollmentType.DROP_IN, fixedSlotId = null, monthlyStartDate = null, active = active)

    @Test
    fun `RF22_withdrawMakesTheStudentInactiveAndFreesTheSlot`() {
        val student = monthly()

        student.withdraw(today)

        assertThat(student.active).isFalse()
        assertThat(student.fixedSlotId).isNull()
        assertThat(student.enrollmentType).isEqualTo(EnrollmentType.MONTHLY)
        assertThat(student.monthlyStartDate).isEqualTo(LocalDate.of(2026, 9, 1))
    }

    @Test
    fun `DI111_withdrawalClosesTheSpanOnThePreviousDay`() {
        val span = monthly(start = LocalDate.of(2026, 9, 1)).withdraw(today)

        assertThat(span).isEqualTo(ClosedMonthlySpan(LocalDate.of(2026, 9, 1), LocalDate.of(2026, 11, 18)))
    }

    @Test
    fun `DI111_withdrawalBeforeAFutureStartClosesNoSpan`() {
        assertThat(monthly(start = today).withdraw(today)).isNull()
        assertThat(monthly(start = today.plusDays(5)).withdraw(today)).isNull()
        assertThat(dropIn().withdraw(today)).isNull()
    }

    @Test
    fun `RF21_withdrawingAnInactiveStudentIsAConflict`() {
        assertThatThrownBy { monthly(active = false).withdraw(today) }.isInstanceOfSatisfying(StudentAlreadyInactive::class.java) {
            assertThat(it.code).isEqualTo("status_conflict")
            assertThat(it.kind).isEqualTo(BusinessErrorKind.CONFLICT)
        }
    }

    @Test
    fun `RF46_reactivateAsMonthlyStartsToday`() {
        val student = dropIn(active = false)

        student.reactivate(EnrollmentType.MONTHLY, today)

        assertThat(student.active).isTrue()
        assertThat(student.enrollmentType).isEqualTo(EnrollmentType.MONTHLY)
        assertThat(student.monthlyStartDate).isEqualTo(today)
        assertThat(student.fixedSlotId).isNull()
    }

    @Test
    fun `RF46_reactivateAsDropInHasNoStartDate`() {
        val student = monthly(active = false, slot = null)

        student.reactivate(EnrollmentType.DROP_IN, today)

        assertThat(student.enrollmentType).isEqualTo(EnrollmentType.DROP_IN)
        assertThat(student.monthlyStartDate).isNull()
    }

    @Test
    fun `RF46_reactivatingAnActiveStudentIsAConflict`() {
        assertThatThrownBy { monthly().reactivate(EnrollmentType.MONTHLY, today) }
            .isInstanceOfSatisfying(StudentAlreadyActive::class.java) { assertThat(it.code).isEqualTo("status_conflict") }
    }

    @Test
    fun `RF05_toDropInClosesTheSpanAndClearsTheSlot`() {
        val student = monthly(start = LocalDate.of(2026, 10, 1))

        val span = student.changeEnrollmentType(EnrollmentType.DROP_IN, today)

        assertThat(span).isEqualTo(ClosedMonthlySpan(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 18)))
        assertThat(student.enrollmentType).isEqualTo(EnrollmentType.DROP_IN)
        assertThat(student.fixedSlotId).isNull()
        assertThat(student.monthlyStartDate).isNull()
    }

    @Test
    fun `RF05_toMonthlyStartsToday`() {
        val student = dropIn()

        val span = student.changeEnrollmentType(EnrollmentType.MONTHLY, today)

        assertThat(span).isNull()
        assertThat(student.enrollmentType).isEqualTo(EnrollmentType.MONTHLY)
        assertThat(student.monthlyStartDate).isEqualTo(today)
    }

    @Test
    fun `RF05_sameTypeIsAConflict`() {
        assertThatThrownBy { monthly().changeEnrollmentType(EnrollmentType.MONTHLY, today) }
            .isInstanceOf(EnrollmentTypeUnchanged::class.java)
    }

    @Test
    fun `RF05_anInactiveStudentCannotChangeType`() {
        assertThatThrownBy { dropIn(active = false).changeEnrollmentType(EnrollmentType.MONTHLY, today) }
            .isInstanceOf(StudentInactive::class.java)
    }

    @Test
    fun `RF06_releaseFixedSlotLeavesTheStudentMonthlyWithoutSlot`() {
        val student = monthly()

        student.releaseFixedSlot(LocalDate.of(2026, 11, 19))

        assertThat(student.fixedSlotId).isNull()
        assertThat(student.enrollmentType).isEqualTo(EnrollmentType.MONTHLY)
        assertThat(student.active).isTrue()
    }

    @Test
    fun `RF20_onlyMonthlyWithFixedSlotCanRequest`() {
        monthly().requireCanRequestWithdrawal()
        assertThatThrownBy { dropIn().requireCanRequestWithdrawal() }.isInstanceOf(NotMonthlyWithFixedSlot::class.java)
        assertThatThrownBy { monthly(slot = null).requireCanRequestWithdrawal() }.isInstanceOf(NotMonthlyWithFixedSlot::class.java)
        assertThatThrownBy { monthly(active = false).requireCanRequestWithdrawal() }.isInstanceOf(StudentInactive::class.java)
    }

    @Test
    fun `RF20_canRequestWithdrawalMatchesTheRequirement`() {
        assertThat(monthly().canRequestWithdrawal()).isTrue()
        assertThat(dropIn().canRequestWithdrawal()).isFalse()
        assertThat(monthly(slot = null).canRequestWithdrawal()).isFalse()
        assertThat(monthly(active = false).canRequestWithdrawal()).isFalse()
    }
}
