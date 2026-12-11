package ar.melocoton.bookings.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class LessonClosureTest {

    // Thursday 19 November 2026, 12:00. The slot is on Tuesdays at 18:00.
    private val now = LocalDateTime.of(2026, 11, 19, 12, 0)
    private val windowEnd = LocalDate.of(2027, 1, 31)
    private val nextTuesday = LocalDate.of(2026, 11, 24)

    private fun violation(
        active: Boolean = true,
        date: LocalDate = nextTuesday,
        closed: Boolean = false,
        at: LocalDateTime = now,
    ) = lessonClosureViolation(
        slotActive = active,
        slotDay = DayOfWeek.TUESDAY,
        slotStartTime = LocalTime.of(18, 0),
        lessonDate = date,
        alreadyClosed = closed,
        windowEnd = windowEnd,
        now = at,
    )

    @Test
    fun `RF51_reasonIsTrimmedAndRequired`() {
        assertThat(closureReason("  Feriado  ")).isEqualTo("Feriado")
        assertThatThrownBy { closureReason("   ") }.isInstanceOf(InvalidClosureReason::class.java)
    }

    @Test
    fun `RF51_reasonLongerThan500IsRejected`() {
        assertThat(closureReason("a".repeat(CLOSURE_REASON_MAX_LENGTH))).hasSize(CLOSURE_REASON_MAX_LENGTH)
        assertThatThrownBy { closureReason("a".repeat(CLOSURE_REASON_MAX_LENGTH + 1)) }
            .isInstanceOf(InvalidClosureReason::class.java)
    }

    @Test
    fun `RF51_aFutureLessonOfAnActiveSlotCanBeClosed`() {
        assertThat(violation()).isNull()
    }

    @Test
    fun `RF51_inactiveSlotCannotBeClosed`() {
        assertThat(violation(active = false)).isInstanceOf(LessonSlotInactive::class.java)
    }

    @Test
    fun `RF51_dateOffTheSlotDayIsInvalid`() {
        assertThat(violation(date = nextTuesday.plusDays(1))).isInstanceOf(InvalidLessonDate::class.java)
    }

    @Test
    fun `CU19_1a_startedLessonCannotBeClosed`() {
        assertThat(violation(date = nextTuesday, at = LocalDateTime.of(2026, 11, 24, 18, 0)))
            .isInstanceOf(LessonAlreadyStarted::class.java)
        assertThat(violation(date = LocalDate.of(2026, 11, 17))).isInstanceOf(LessonAlreadyStarted::class.java)
    }

    @Test
    fun `CU19_1b_closedLessonCannotBeClosedAgain`() {
        assertThat(violation(closed = true)).isInstanceOf(LessonAlreadyClosed::class.java)
    }

    @Test
    fun `DI198_lessonAfterTheWindowEndCannotBeClosed`() {
        val violation = violation(date = LocalDate.of(2027, 2, 2))

        assertThat(violation).isInstanceOf(InvalidLessonDate::class.java)
        assertThat(violation!!.message).contains("31/01/2027")
        assertThat(violation(date = LocalDate.of(2027, 1, 26))).isNull()
    }

    @Test
    fun `CU19_checksRunInTheDocumentedOrder`() {
        // Inactive beats a wrong weekday; a wrong weekday beats started; started beats closed; closed beats the window.
        assertThat(violation(active = false, date = LocalDate.of(2026, 11, 17))).isInstanceOf(LessonSlotInactive::class.java)
        assertThat(violation(date = LocalDate.of(2026, 11, 18), closed = true)).isInstanceOf(InvalidLessonDate::class.java)
        assertThat(violation(date = LocalDate.of(2026, 11, 17), closed = true)).isInstanceOf(LessonAlreadyStarted::class.java)
        assertThat(violation(date = LocalDate.of(2027, 2, 2), closed = true)).isInstanceOf(LessonAlreadyClosed::class.java)
    }

    @Test
    fun `RF51_requireClosableThrowsTheViolationAndRequireNotClosedRejectsAClosedLesson`() {
        assertThatThrownBy {
            requireClosable(
                slotActive = true,
                slotDay = DayOfWeek.TUESDAY,
                slotStartTime = LocalTime.of(18, 0),
                lessonDate = nextTuesday,
                alreadyClosed = true,
                windowEnd = windowEnd,
                now = now,
            )
        }.isInstanceOf(LessonAlreadyClosed::class.java)
        assertThatThrownBy { requireNotClosed(true) }.isInstanceOf(LessonAlreadyClosed::class.java)
        requireNotClosed(false)
    }
}
