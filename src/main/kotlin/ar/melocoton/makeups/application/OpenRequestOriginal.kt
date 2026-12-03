package ar.melocoton.makeups.application

import ar.melocoton.makeups.application.port.MakeupRequestQueries
import java.time.LocalDateTime

/** The absence the student has an open request on, if any. An open request that already expired does not count (DI-151). */
fun MakeupRequestQueries.openRequestOriginalId(studentId: Long, now: LocalDateTime): Long? =
    findOpenByStudent(studentId)?.request?.takeIf { it.isOpen(now) }?.originalBookingId
