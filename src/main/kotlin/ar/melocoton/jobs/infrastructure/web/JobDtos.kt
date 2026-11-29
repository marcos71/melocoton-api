package ar.melocoton.jobs.infrastructure.web

import ar.melocoton.jobs.application.JobResult
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant

/** What a job run did. */
data class JobRunResponse(
    @field:Schema(example = "close-attendance")
    val job: String,
    @field:Schema(description = "How many rows the run changed; 0 when there was nothing left to do")
    val affected: Int,
    @field:Schema(type = "string", format = "date-time", description = "When the run happened, in UTC")
    val ranAt: Instant,
)

fun JobResult.toResponse(job: String) = JobRunResponse(job = job, affected = affected, ranAt = ranAt)
