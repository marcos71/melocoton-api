package ar.melocoton.students.application.port

import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.payments.domain.MonthlyStanding
import ar.melocoton.pieces.domain.PieceStatus
import ar.melocoton.students.domain.EnrollmentType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** The fixed slot of a student, as the screens show it (D-26). */
data class FixedSlotSummary(val id: Long, val dayOfWeek: DayOfWeek, val startTime: LocalTime, val endTime: LocalTime)

/** A row of the students list (CU-02, RF-05). */
data class StudentSummary(
    val id: Long,
    val name: String,
    val enrollmentType: EnrollmentType,
    val fixedSlot: FixedSlotSummary?,
    val active: Boolean,
    /** The 1st of the month the student leaves, when the withdrawal is scheduled (DI-187). */
    val withdrawalEffectiveDate: LocalDate? = null,
)

/** A row of the students directory: what the assistant teacher may read of a student (RF-62, D-29, DI-76). */
data class StudentDirectoryEntry(val id: Long, val name: String, val phone: String, val active: Boolean)

/** A student's profile data (CU-02, DI-46). The payment standing is added by the use case (RN-12). */
data class StudentProfile(
    val id: Long,
    val name: String,
    val email: String,
    val phone: String,
    val active: Boolean,
    val enrollmentType: EnrollmentType,
    val monthlyStartDate: LocalDate?,
    val fixedSlot: FixedSlotSummary?,
    /** The 1st of the month the student leaves, when the withdrawal is scheduled (DI-187). */
    val withdrawalEffectiveDate: LocalDate? = null,
    /** Scheduled classes that have not started, by date and start time (DI-46). */
    val upcomingLessons: List<UpcomingLesson> = emptyList(),
    /** Null only when the student has no monthly span at all, current or closed (DI-111, DI-174). */
    val monthlyStanding: MonthlyStanding? = null,
)

/** A scheduled class of a student (DI-46): a booking with its slot's day and time. */
data class UpcomingLesson(
    val bookingId: Long,
    val lessonDate: LocalDate,
    val slotId: Long,
    val dayOfWeek: DayOfWeek,
    val startTime: LocalTime,
    val endTime: LocalTime,
    val type: BookingType,
)

/** A piece of a student that is still in the workshop: not Finished and not voided (CU-11 2a). */
data class UnfinishedPiece(val id: Long, val name: String, val status: PieceStatus)
