package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.LessonAlreadyClosed
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.bookings.domain.NewLessonClosure
import ar.melocoton.schema.SchemaFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.assertj.core.api.Assertions.entry
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.LocalDate

/** The closure adapter against the test database; each test is rolled back. */
@SpringBootTest
@Transactional
class LessonClosureRepositoryJdbcTest(
    @Autowired private val closures: LessonClosureRepository,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val teacher = fixtures.user("LEAD_TEACHER")
    private val createdAt = Instant.parse("2002-03-01T15:00:00Z")

    private fun close(slotId: Long, date: LocalDate) =
        closures.create(NewLessonClosure(slotId, date, "Feriado", teacher, createdAt))

    @Test
    fun `RF51_createStoresTheClosureAndExistsFindsIt`() {
        val slot = fixtures.slot()

        val closure = close(slot, LocalDate.of(2002, 3, 5))

        assertThat(closure.id).isPositive()
        assertThat(closure.reason).isEqualTo("Feriado")
        assertThat(closure.createdAt).isEqualTo(createdAt)
        assertThat(closures.exists(slot, LocalDate.of(2002, 3, 5))).isTrue()
        assertThat(closures.exists(slot, LocalDate.of(2002, 3, 12))).isFalse()
    }

    @Test
    fun `RF63_findReturnsTheClosureOfTheLessonOrNull`() {
        val slot = fixtures.slot()
        val created = close(slot, LocalDate.of(2002, 3, 5))

        assertThat(closures.find(slot, LocalDate.of(2002, 3, 5))).isEqualTo(created)
        assertThat(closures.find(slot, LocalDate.of(2002, 3, 12))).isNull()
    }

    @Test
    fun `RF63_findByLessonsReturnsOnlyTheClosedOnes`() {
        val slot = fixtures.slot()
        val otherSlot = fixtures.slot()
        val first = close(slot, LocalDate.of(2002, 3, 5))
        val second = close(otherSlot, LocalDate.of(2002, 3, 12))
        val notClosed = LessonKey(slot, LocalDate.of(2002, 3, 12))

        val found = closures.findByLessons(listOf(LessonKey(slot, first.lessonDate), LessonKey(otherSlot, second.lessonDate), notClosed))

        assertThat(found).containsOnly(
            entry(LessonKey(slot, first.lessonDate), first),
            entry(LessonKey(otherSlot, second.lessonDate), second),
        )
        assertThat(closures.findByLessons(emptyList())).isEmpty()
    }

    @Test
    fun `CU19_1b_closingTheSameLessonTwiceIsLessonAlreadyClosed`() {
        val slot = fixtures.slot()
        close(slot, LocalDate.of(2002, 3, 5))

        assertThatThrownBy { close(slot, LocalDate.of(2002, 3, 5)) }.isInstanceOf(LessonAlreadyClosed::class.java)
    }

    @Test
    fun `DI198_findClosedDatesReadsOneSlotInsideTheRange`() {
        val slot = fixtures.slot()
        val otherSlot = fixtures.slot()
        listOf("2002-03-05", "2002-03-12", "2002-03-26").forEach { close(slot, LocalDate.parse(it)) }
        close(otherSlot, LocalDate.of(2002, 3, 19))

        val dates = closures.findClosedDates(slot, LocalDate.of(2002, 3, 5), LocalDate.of(2002, 3, 19))

        assertThat(dates).containsExactlyInAnyOrder(LocalDate.of(2002, 3, 5), LocalDate.of(2002, 3, 12))
    }

    @Test
    fun `DI199_findClosedLessonsAcceptsAnOpenEndedRangeAndNoSlots`() {
        val slot = fixtures.slot()
        val otherSlot = fixtures.slot()
        close(slot, LocalDate.of(2002, 3, 5))
        close(slot, LocalDate.of(2002, 3, 26))
        close(otherSlot, LocalDate.of(2002, 3, 12))

        val bounded = closures.findClosedLessons(listOf(slot, otherSlot), LocalDate.of(2002, 3, 6), LocalDate.of(2002, 3, 20))
        val openEnded = closures.findClosedLessons(listOf(slot), LocalDate.of(2002, 3, 6), null)

        assertThat(bounded).containsExactly(LessonKey(otherSlot, LocalDate.of(2002, 3, 12)))
        assertThat(openEnded).containsExactly(LessonKey(slot, LocalDate.of(2002, 3, 26)))
        assertThat(closures.findClosedLessons(emptyList(), LocalDate.of(2002, 1, 1), null)).isEmpty()
    }
}
