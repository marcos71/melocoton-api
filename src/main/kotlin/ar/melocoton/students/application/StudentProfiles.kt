package ar.melocoton.students.application

import ar.melocoton.bookings.domain.lessonHasStarted
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.MonthlyStanding
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.UpcomingLesson
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * A student's profile with the scheduled classes that have not started (DI-46). The profile and the
 * bookings are two reads; whether a lesson has started is decided by the bookings domain. The order of
 * the lessons is the one the adapter gives (date, start time, id).
 */
internal fun StudentQueries.findProfileWithLessons(id: Long, now: LocalDateTime): StudentProfile? =
    findProfile(id)?.let { profile ->
        profile.copy(
            upcomingLessons = findUpcomingLessons(id, now.toLocalDate())
                .filterNot { lessonHasStarted(it.lessonDate, it.startTime, now) },
        )
    }

/**
 * The student's next scheduled lesson that has not started (DI-221), of any type. A closed lesson never shows up
 * because closing it cancels its bookings (DI-199). Same rule as [findProfileWithLessons].
 * It reads two lessons: at most one lesson today has already started, so the second one is never started.
 */
internal fun StudentQueries.findNextLesson(id: Long, now: LocalDateTime): UpcomingLesson? =
    findUpcomingLessons(id, now.toLocalDate(), limit = 2).firstOrNull { !lessonHasStarted(it.lessonDate, it.startTime, now) }

/** The payment standing of the student from its spans (RN-12, DI-122). Null for a drop-in who was never monthly (DI-121). */
internal fun PaymentQueries.standingOf(studentId: Long, paymentDueDay: Int, today: LocalDate): MonthlyStanding? =
    findPayer(studentId)?.standing(paymentDueDay, today)

/** The profile with the payment standing of the student (see [standingOf]). */
internal fun StudentProfile.withStandingFrom(payments: PaymentQueries, paymentDueDay: Int, today: LocalDate): StudentProfile =
    copy(monthlyStanding = payments.standingOf(id, paymentDueDay, today))
