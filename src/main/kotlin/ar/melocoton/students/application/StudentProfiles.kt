package ar.melocoton.students.application

import ar.melocoton.bookings.domain.lessonHasStarted
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentQueries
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

/** The profile with the payment standing of the student, from its spans (RN-12, DI-122). Null for a drop-in who was never monthly (DI-121). */
internal fun StudentProfile.withStandingFrom(payments: PaymentQueries, paymentDueDay: Int, today: LocalDate): StudentProfile =
    copy(monthlyStanding = payments.findPayer(id)?.standing(paymentDueDay, today))
