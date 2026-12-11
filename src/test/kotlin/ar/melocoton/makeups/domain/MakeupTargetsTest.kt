package ar.melocoton.makeups.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class MakeupTargetsTest {

    // Tuesday 10 November 2026, 10:00; the slot meets on Thursdays at 18:00.
    private val now = LocalDateTime.of(2026, 11, 10, 10, 0)
    private val thursday = LocalDate.of(2026, 11, 12)
    private val horizonEnd = horizonEnd(now.toLocalDate(), 60)

    private fun lesson(
        date: LocalDate = thursday,
        day: DayOfWeek = DayOfWeek.THURSDAY,
        active: Boolean = true,
        start: LocalTime = LocalTime.of(18, 0),
        occupancy: Int = 3,
        closed: Boolean = false,
    ) = TargetLesson(7, day, active, date, start, start.plusHours(2), occupancy, closed)

    private fun invalid(
        lesson: TargetLesson,
        busy: Set<LocalDate> = emptySet(),
        horizon: LocalDate? = horizonEnd,
        lastLessonDate: LocalDate? = null,
    ) = assertThatThrownBy { requireValidTarget(lesson, busy, horizon, lastLessonDate, now) }.isInstanceOf(InvalidTarget::class.java)

    @Test
    fun `RF18_aFreeFutureLessonOfAnActiveSlotIsValid`() {
        assertThatCode { requireValidTarget(lesson(), emptySet(), horizonEnd, null, now) }.doesNotThrowAnyException()
        assertThat(isValidTarget(lesson(), emptySet(), horizonEnd, null, now)).isTrue()
    }

    @Test
    fun `RF18_anInactiveSlotIsInvalid`() {
        invalid(lesson(active = false)).hasMessageContaining("disponible")
    }

    @Test
    fun `RF18_aDateOnAnotherDayOfTheWeekIsInvalid`() {
        invalid(lesson(date = thursday.plusDays(1))).hasMessageContaining("día")
    }

    @Test
    fun `RF18_aLessonThatAlreadyStartedIsInvalid`() {
        invalid(lesson(date = now.toLocalDate(), day = DayOfWeek.TUESDAY, start = LocalTime.of(10, 0)))
            .hasMessageContaining("empezó")
    }

    @Test
    fun `RN18_closedLessonIsNotAValidTarget`() {
        invalid(lesson(closed = true)).hasMessageContaining("cerrada")
        assertThat(isValidTarget(lesson(closed = true), emptySet(), null, null, now)).isFalse()
    }

    @Test
    fun `RF18_aLessonBeyondTheHorizonIsInvalid`() {
        invalid(lesson(date = LocalDate.of(2027, 1, 14))).hasMessageContaining("plazo")
    }

    @Test
    fun `RN18_DI187_targetAfterLastLessonDateIsInvalid`() {
        val lastLesson = thursday.minusDays(1)

        invalid(lesson(), lastLessonDate = lastLesson).hasMessageContaining("fecha de baja")
        // The counter-proposal has no horizon but the bound still applies.
        invalid(lesson(), horizon = null, lastLessonDate = lastLesson).hasMessageContaining("fecha de baja")
        assertThat(isValidTarget(lesson(), emptySet(), null, lastLesson, now)).isFalse()
        assertThat(isValidTarget(lesson(), emptySet(), null, thursday, now)).isTrue()
    }

    @Test
    fun `RF18_aDayWhereTheStudentHasAnotherLessonIsInvalid`() {
        invalid(lesson(), busy = setOf(thursday)).hasMessageContaining("ya tiene")
    }

    @Test
    fun `DI146_day60IsInsideTheHorizonAndDay61IsNot`() {
        val day60 = LocalDate.of(2027, 1, 9) // Saturday
        val day61 = day60.plusDays(1)
        assertThat(horizonEnd).isEqualTo(day60)

        assertThat(isValidTarget(lesson(date = day60, day = DayOfWeek.SATURDAY), emptySet(), horizonEnd, null, now)).isTrue()
        assertThat(isValidTarget(lesson(date = day61, day = DayOfWeek.SUNDAY), emptySet(), horizonEnd, null, now)).isFalse()
    }

    @Test
    fun `DI146_withoutHorizonAFarLessonIsValid`() {
        val far = LocalDate.of(2027, 6, 3)

        assertThat(isValidTarget(lesson(date = far), emptySet(), null, null, now)).isTrue()
    }

    @Test
    fun `RF18_aFullLessonIsStillAValidTarget`() {
        assertThat(isValidTarget(lesson(occupancy = 12), emptySet(), horizonEnd, null, now)).isTrue()
    }

    @Test
    fun `RF18_lessonDatesListsTheDaysOfTheWeekInclusive`() {
        val dates = lessonDates(DayOfWeek.THURSDAY, LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 26))

        assertThat(dates).containsExactly(thursday, thursday.plusDays(7), thursday.plusDays(14))
    }

    @Test
    fun `RN18_closedLessonIsNotOffered`() {
        val open = lesson()
        val closed = lesson(start = LocalTime.of(20, 0), closed = true)

        val result = validTargets(listOf(open, closed), emptySet(), horizonEnd, null, 12, now)

        assertThat(result).containsExactly(open)
    }

    @Test
    fun `RF18_validTargetsKeepsOnlyFreeValidLessonsOrderedByDateAndTime`() {
        val later = lesson(date = thursday.plusDays(7))
        val evening = lesson(start = LocalTime.of(20, 0))
        val early = lesson(start = LocalTime.of(9, 0))
        val full = lesson(start = LocalTime.of(12, 0), occupancy = 12)
        val inactive = lesson(active = false)

        val result = validTargets(listOf(later, evening, full, inactive, early), emptySet(), horizonEnd, null, 12, now)

        assertThat(result).containsExactly(early, evening, later)
    }
}
