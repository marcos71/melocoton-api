package ar.melocoton.students.application

import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.MonthlyStanding
import ar.melocoton.pieces.domain.PieceStatus
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.application.port.UpcomingLesson
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * What the student sees on the home screen (CU-21, RF-55): the next lesson (DI-221), the pieces by status (DI-222)
 * and the payment standing, null for a drop-in who was never monthly (DI-174).
 */
data class StudentHome(
    val nextLesson: UpcomingLesson?,
    val pieceCounts: Map<PieceStatus, Int>,
    val monthlyStanding: MonthlyStanding?,
)

/** CU-21 steps 1 and 2, DI-203: the student's own home. */
@Service
class GetMyHome(
    private val students: StudentQueries,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun get(studentId: Long): StudentHome {
        val now = WorkshopTime.now(clock)
        return StudentHome(
            nextLesson = students.findNextLesson(studentId, now),
            pieceCounts = students.countPiecesByStatus(studentId),
            monthlyStanding = payments.standingOf(studentId, settings.get().paymentDueDay, now.toLocalDate()),
        )
    }
}
