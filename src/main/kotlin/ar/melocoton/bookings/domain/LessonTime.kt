package ar.melocoton.bookings.domain

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** A lesson has started once its date and the slot's start time are not after [now] (workshop zone). */
fun lessonHasStarted(lessonDate: LocalDate, slotStartTime: LocalTime, now: LocalDateTime): Boolean =
    !LocalDateTime.of(lessonDate, slotStartTime).isAfter(now)

/** The first date, from today on, whose lesson of a slot starting at [slotStartTime] has not started. */
fun firstUnstartedLessonDate(slotStartTime: LocalTime, now: LocalDateTime): LocalDate =
    if (slotStartTime > now.toLocalTime()) now.toLocalDate() else now.toLocalDate().plusDays(1)

/** Where a lesson stands in its day (RF-41). */
enum class LessonPhase { UPCOMING, IN_PROGRESS, FINISHED }

fun lessonPhase(lessonDate: LocalDate, startTime: LocalTime, endTime: LocalTime, now: LocalDateTime): LessonPhase = when {
    now < LocalDateTime.of(lessonDate, startTime) -> LessonPhase.UPCOMING
    now < LocalDateTime.of(lessonDate, endTime) -> LessonPhase.IN_PROGRESS
    else -> LessonPhase.FINISHED
}
