package ar.melocoton.students.application

import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentProfile
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.domain.StudentNotFound
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * CU-02, DI-46: a student's profile with the payment standing of a monthly student (RN-12). A drop-in or an
 * inactive student has no standing (DI-121, DI-122).
 */
@Service
class GetStudent(
    private val students: StudentQueries,
    private val payments: PaymentQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun get(id: Long): StudentProfile {
        val now = WorkshopTime.now(clock)
        val profile = students.findProfileWithLessons(id, now) ?: throw StudentNotFound()
        val standing = payments.findPayer(id)?.standing(settings.get().paymentDueDay, now.toLocalDate())
        return profile.copy(monthlyStanding = standing)
    }
}
