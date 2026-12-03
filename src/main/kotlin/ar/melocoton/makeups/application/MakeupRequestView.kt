package ar.melocoton.makeups.application

import ar.melocoton.makeups.application.port.MakeupRequestRow
import ar.melocoton.makeups.domain.MakeupRequestStatus
import ar.melocoton.makeups.domain.RequestCloseReason
import java.time.LocalDateTime

/** A request as the screens show it: the stored data with the status and close reason it has at a moment (RN-21). */
data class MakeupRequestView(
    val row: MakeupRequestRow,
    val status: MakeupRequestStatus,
    val closeReason: RequestCloseReason?,
)

fun MakeupRequestRow.viewAt(now: LocalDateTime) =
    MakeupRequestView(this, request.effectiveStatus(now), request.effectiveCloseReason(now))
