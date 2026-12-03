package ar.melocoton.makeups.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.MonthEntitlement
import ar.melocoton.bookings.domain.monthEntitlements
import ar.melocoton.makeups.application.port.MakeupRequestQueries
import ar.melocoton.settings.application.port.SettingsRepository
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.students.application.port.StudentQueries
import ar.melocoton.students.domain.StudentNotFound
import ar.melocoton.students.domain.hasMakeupEntitlement
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** RF-13: the state of each month's make-up entitlement (RN-01, DI-147). Read only: it takes no locks. */
@Service
@Transactional(readOnly = true)
class GetMakeupEntitlements(
    private val students: StudentQueries,
    private val bookings: BookingRepository,
    private val requests: MakeupRequestQueries,
    private val settings: SettingsRepository,
    private val clock: Clock,
) {

    /** Newest month first; empty for a drop-in student, who has no make-up right. */
    fun entitlements(studentId: Long): List<MonthEntitlement> {
        val profile = students.findProfile(studentId) ?: throw StudentNotFound()
        if (!hasMakeupEntitlement(profile.enrollmentType)) return emptyList()
        val now = WorkshopTime.now(clock)
        return monthEntitlements(
            absences = bookings.findFixedAbsences(studentId),
            makeups = bookings.findMakeupRecords(studentId),
            openRequestOriginalId = requests.openRequestOriginalId(studentId, now),
            absenceMaxAgeMonths = settings.get().absenceMaxAgeMonths,
            now = now,
        )
    }
}
