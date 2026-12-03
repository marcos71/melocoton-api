package ar.melocoton.makeups.application.port

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** What the student is told when the teacher counter-proposes a lesson (RF-57). [expiresAt] is in workshop time. */
data class CounterProposalNotice(
    val to: String,
    val studentName: String,
    val proposedDate: LocalDate,
    val startTime: LocalTime,
    val expiresAt: LocalDateTime,
)

/** Output port: tells the student about a counter-proposal. */
fun interface CounterProposalSender {
    fun send(notice: CounterProposalNotice)
}
