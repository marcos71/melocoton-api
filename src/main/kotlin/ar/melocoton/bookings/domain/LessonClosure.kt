package ar.melocoton.bookings.domain

import ar.melocoton.shared.domain.BusinessRuleViolation
import ar.melocoton.shared.domain.WorkshopTime
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** A lesson the lead teacher closed: nobody comes that day (RF-51, D-47). It cannot be reopened (D-48). */
data class LessonClosure(
    val id: Long,
    val slotId: Long,
    val lessonDate: LocalDate,
    val reason: String,
    val createdBy: Long,
    val createdAt: Instant,
)

/** DI-216: the day the lesson was closed, in the workshop's zone (not UTC, not the system's). */
val LessonClosure.closedOn: LocalDate get() = createdAt.atZone(WorkshopTime.ZONE).toLocalDate()

/** A closure not stored yet. */
data class NewLessonClosure(
    val slotId: Long,
    val lessonDate: LocalDate,
    val reason: String,
    val createdBy: Long,
    val createdAt: Instant,
)

const val CLOSURE_REASON_MAX_LENGTH = 500

private val DISPLAY_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy")

/**
 * The reason without surrounding spaces (RF-51).
 *
 * @throws InvalidClosureReason it is blank or longer than [CLOSURE_REASON_MAX_LENGTH]
 */
fun closureReason(raw: String): String {
    val reason = raw.trim()
    if (reason.isEmpty()) throw InvalidClosureReason("Indicá el motivo del cierre.")
    if (reason.length > CLOSURE_REASON_MAX_LENGTH) {
        throw InvalidClosureReason("El motivo no puede superar los $CLOSURE_REASON_MAX_LENGTH caracteres.")
    }
    return reason
}

/**
 * Why a lesson cannot be closed, or null when it can (CU-19 1a-1c, DI-198). The checks go in this order:
 * inactive slot, date off the slot's weekday, lesson already started (past dates too), already closed,
 * and beyond the rolling window end.
 *
 * @param windowEnd last day the rolling window covers: no lesson after it can be closed
 * @param now in the workshop's time zone
 */
fun lessonClosureViolation(
    slotActive: Boolean,
    slotDay: DayOfWeek,
    slotStartTime: LocalTime,
    lessonDate: LocalDate,
    alreadyClosed: Boolean,
    windowEnd: LocalDate,
    now: LocalDateTime,
): BusinessRuleViolation? = when {
    !slotActive -> LessonSlotInactive()
    lessonDate.dayOfWeek != slotDay -> InvalidLessonDate("La fecha no corresponde al día del turno.")
    lessonHasStarted(lessonDate, slotStartTime, now) -> LessonAlreadyStarted()
    alreadyClosed -> LessonAlreadyClosed()
    lessonDate > windowEnd -> InvalidLessonDate("Solo se pueden cerrar clases hasta el ${windowEnd.format(DISPLAY_DATE)}.")
    else -> null
}

/** Throws what [lessonClosureViolation] finds. */
fun requireClosable(
    slotActive: Boolean,
    slotDay: DayOfWeek,
    slotStartTime: LocalTime,
    lessonDate: LocalDate,
    alreadyClosed: Boolean,
    windowEnd: LocalDate,
    now: LocalDateTime,
) {
    lessonClosureViolation(
        slotActive = slotActive,
        slotDay = slotDay,
        slotStartTime = slotStartTime,
        lessonDate = lessonDate,
        alreadyClosed = alreadyClosed,
        windowEnd = windowEnd,
        now = now,
    )?.let { throw it }
}

/** A closed lesson is not given, so nobody can book it (RN-18, RF-51). */
fun requireNotClosed(closed: Boolean) {
    if (closed) throw LessonAlreadyClosed()
}
