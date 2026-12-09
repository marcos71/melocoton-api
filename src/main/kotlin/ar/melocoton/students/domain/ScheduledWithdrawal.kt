package ar.melocoton.students.domain

import java.time.LocalDate

/**
 * DI-187: the 1st of next month for a monthly student whose current month is paid; null means the withdrawal is
 * immediate (unpaid month, or a drop-in student).
 */
fun withdrawalEffectiveDate(enrollmentType: EnrollmentType, currentMonthPaid: Boolean, today: LocalDate): LocalDate? =
    if (enrollmentType == EnrollmentType.MONTHLY && currentMonthPaid) today.withDayOfMonth(1).plusMonths(1) else null

/** The last day a student with a scheduled withdrawal still attends; null when none is scheduled. */
fun lastLessonDate(withdrawalEffectiveDate: LocalDate?): LocalDate? = withdrawalEffectiveDate?.minusDays(1)

/** True when a withdrawal with [effectiveDate] (null: immediate) takes away the lesson of [lessonDate] (DI-187). */
fun isCancelledByWithdrawal(lessonDate: LocalDate, effectiveDate: LocalDate?): Boolean =
    effectiveDate == null || lessonDate >= effectiveDate

/**
 * A student without a scheduled withdrawal can be acted on. For callers that hold a read profile.
 *
 * @throws WithdrawalScheduled the withdrawal is already scheduled
 */
fun requireNotScheduled(withdrawalEffectiveDate: LocalDate?) {
    if (withdrawalEffectiveDate != null) throw WithdrawalScheduled(withdrawalEffectiveDate)
}
