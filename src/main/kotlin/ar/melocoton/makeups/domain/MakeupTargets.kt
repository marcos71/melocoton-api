package ar.melocoton.makeups.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** A lesson (slot and date) offered or chosen as the target of a make-up, with its current occupancy. */
data class TargetLesson(
    val slotId: Long,
    val slotDay: DayOfWeek,
    val slotActive: Boolean,
    val lessonDate: LocalDate,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val occupancy: Int,
) {
    val startsAt: LocalDateTime get() = LocalDateTime.of(lessonDate, startTime)
}

/** Last day a student can request a make-up for, inclusive (RN-18, DI-146). */
fun horizonEnd(requestDate: LocalDate, horizonDays: Int): LocalDate = requestDate.plusDays(horizonDays.toLong())

/** Every date from [from] to [to], both inclusive, that falls on [day]. */
fun lessonDates(day: DayOfWeek, from: LocalDate, to: LocalDate): List<LocalDate> =
    generateSequence(from) { it.plusDays(1) }
        .takeWhile { it <= to }
        .filter { it.dayOfWeek == day }
        .toList()

/**
 * Throws [InvalidTarget] when [lesson] cannot be a make-up target (RN-18). A null [horizonEnd] means no
 * horizon: it is the teacher's counter-proposal (DI-146). Capacity is not checked here: the use cases apply
 * the bookings rule where capacity matters.
 *
 * @param studentBusyDates dates where the student already has a SCHEDULED or PRESENT booking.
 */
fun requireValidTarget(
    lesson: TargetLesson,
    studentBusyDates: Set<LocalDate>,
    horizonEnd: LocalDate?,
    now: LocalDateTime,
) {
    targetViolation(lesson, studentBusyDates, horizonEnd, now)?.let { throw it }
}

/** True when [requireValidTarget] finds no violation. Capacity is ignored on purpose (DI-142). */
fun isValidTarget(
    lesson: TargetLesson,
    studentBusyDates: Set<LocalDate>,
    horizonEnd: LocalDate?,
    now: LocalDateTime,
): Boolean = targetViolation(lesson, studentBusyDates, horizonEnd, now) == null

private fun targetViolation(
    lesson: TargetLesson,
    studentBusyDates: Set<LocalDate>,
    horizonEnd: LocalDate?,
    now: LocalDateTime,
): InvalidTarget? = when {
    !lesson.slotActive -> InvalidTarget("Esa clase ya no está disponible.")
    lesson.lessonDate.dayOfWeek != lesson.slotDay -> InvalidTarget("La fecha no corresponde al día de esa clase.")
    lesson.startsAt <= now -> InvalidTarget("Esa clase ya empezó.")
    horizonEnd != null && lesson.lessonDate > horizonEnd ->
        InvalidTarget("Esa clase queda fuera del plazo para recuperar.")
    lesson.lessonDate in studentBusyDates -> InvalidTarget("El alumno ya tiene una clase ese día.")
    else -> null
}

/** The valid lessons with a free place, by date and start time: what the lists offer. */
fun validTargets(
    lessons: List<TargetLesson>,
    studentBusyDates: Set<LocalDate>,
    horizonEnd: LocalDate?,
    capacity: Int,
    now: LocalDateTime,
): List<TargetLesson> = lessons
    .filter { it.occupancy < capacity && isValidTarget(it, studentBusyDates, horizonEnd, now) }
    .sortedWith(compareBy({ it.lessonDate }, { it.startTime }))
