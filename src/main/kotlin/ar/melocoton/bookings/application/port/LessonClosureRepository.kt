package ar.melocoton.bookings.application.port

import ar.melocoton.bookings.domain.LessonClosure
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.bookings.domain.NewLessonClosure
import java.time.LocalDate

/** Output port for lesson closures (RF-51). A closure is insert-only: a closed lesson is never reopened (D-48). */
interface LessonClosureRepository {

    /** @throws ar.melocoton.bookings.domain.LessonAlreadyClosed the unique (slot_id, lesson_date) was hit */
    fun create(closure: NewLessonClosure): LessonClosure

    /** Whether the lesson is closed. Read it holding the slot lock when the answer decides a write (D-43). */
    fun exists(slotId: Long, lessonDate: LocalDate): Boolean

    /** The closure of the lesson, or null when it is not closed. A plain read: closures are immutable. */
    fun find(slotId: Long, lessonDate: LocalDate): LessonClosure?

    /** The closures of the given lessons; a lesson that is not closed is absent from the map. A plain read: closures are immutable. */
    fun findByLessons(lessons: Collection<LessonKey>): Map<LessonKey, LessonClosure>

    /** The closed dates of the slot from [from] to [to] inclusive. */
    fun findClosedDates(slotId: Long, from: LocalDate, to: LocalDate): Set<LocalDate>

    /** The closed lessons of the slots from [from] to [to] inclusive; [to] null means no upper bound (closures only exist inside the window, so the set is finite). */
    fun findClosedLessons(slotIds: Collection<Long>, from: LocalDate, to: LocalDate?): Set<LessonKey>
}
