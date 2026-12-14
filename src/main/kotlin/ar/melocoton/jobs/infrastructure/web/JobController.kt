package ar.melocoton.jobs.infrastructure.web

import ar.melocoton.jobs.application.ApplyScheduledWithdrawals
import ar.melocoton.jobs.application.CloseAttendance
import ar.melocoton.jobs.application.CloseInterruptedAiCalls
import ar.melocoton.jobs.application.ExpireAbsences
import ar.melocoton.jobs.application.ExpireMakeupRequests
import ar.melocoton.jobs.application.ExtendFixedBookingWindow
import ar.melocoton.shared.infrastructure.web.ErrorResponse
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.responses.ApiResponses
import io.swagger.v3.oas.annotations.security.SecurityRequirement
import io.swagger.v3.oas.annotations.tags.Tag
import org.slf4j.LoggerFactory
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

private const val CLOSE_ATTENDANCE = "close-attendance"
private const val APPLY_SCHEDULED_WITHDRAWALS = "apply-scheduled-withdrawals"
private const val EXPIRE_COUNTER_PROPOSALS = "expire-counter-proposals"
private const val EXPIRE_PENDING_REQUESTS = "expire-pending-requests"
private const val EXPIRE_ABSENCES = "expire-absences"
private const val EXTEND_ROLLING_WINDOW = "extend-rolling-window"
private const val CLOSE_INTERRUPTED_AI_CALLS = "close-interrupted-ai-calls"

/** The scheduled jobs, called by the timer with the service token (D-55). The rule is in ServiceTokenSecurityConfig. */
@RestController
@RequestMapping("/api/v1/jobs")
@Tag(name = "Jobs")
@SecurityRequirement(name = "serviceToken")
class JobController(
    private val closeAttendance: CloseAttendance,
    private val applyScheduledWithdrawals: ApplyScheduledWithdrawals,
    private val expireMakeupRequests: ExpireMakeupRequests,
    private val expireAbsences: ExpireAbsences,
    private val extendFixedBookingWindow: ExtendFixedBookingWindow,
    private val closeInterruptedAiCalls: CloseInterruptedAiCalls,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @PostMapping("/$CLOSE_ATTENDANCE")
    @Operation(
        operationId = "closeAttendance",
        summary = "Close the attendance of the lessons whose day is over (CU-18, RF-59, RN-21)",
        description = "Every scheduled booking with a lesson date on or before the last closed day (today from " +
            "23:59, yesterday before) becomes unrecorded. Idempotent: a second run changes nothing.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The run finished; affected is the number of bookings it closed"),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated: the service token is missing or wrong",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy; the timer runs it again",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun closeAttendance(): JobRunResponse {
        val result = closeAttendance.close()
        // After the use case, so after the commit: the line only says a run that really happened (RNF-18).
        log.info("job={} affected={} ranAt={}", CLOSE_ATTENDANCE, result.affected, result.ranAt)
        return result.toResponse(CLOSE_ATTENDANCE)
    }

    @PostMapping("/$APPLY_SCHEDULED_WITHDRAWALS")
    @Operation(
        operationId = "applyScheduledWithdrawals",
        summary = "Apply the scheduled withdrawals that are due (RF-21, RN-21, DI-187)",
        description = "Every active student whose withdrawal effective date is today or earlier becomes inactive without a fixed slot. " +
            "Idempotent: a second run changes nothing, and a missed run is made up by the next one.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The run finished; affected is the number of students it withdrew"),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated: the service token is missing or wrong",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy for at least one student; the others were applied and the timer runs it again",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun applyScheduledWithdrawals(): JobRunResponse {
        val result = applyScheduledWithdrawals.apply()
        // After the use case, so after the commit: the line only says a run that really happened (RNF-18).
        log.info("job={} affected={} ranAt={}", APPLY_SCHEDULED_WITHDRAWALS, result.affected, result.ranAt)
        return result.toResponse(APPLY_SCHEDULED_WITHDRAWALS)
    }

    @PostMapping("/$EXPIRE_COUNTER_PROPOSALS")
    @Operation(
        operationId = "expireCounterProposals",
        summary = "Expire the counter-proposals that are due (CU-16, RF-48, RN-19, RN-21)",
        description = "Every counter-proposed make-up request past its expiry (the earlier of its time to live and the proposed lesson start) is cancelled as expired. The entitlement is not consumed. Idempotent: a second run changes nothing.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The run finished; affected is the number of requests it expired"),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated: the service token is missing or wrong",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy for at least one student; the others were applied and the timer runs it again",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun expireCounterProposals(): JobRunResponse {
        val result = expireMakeupRequests.expireCounterProposals()
        // After the use case, so after the commit: the line only says a run that really happened (RNF-18).
        log.info("job={} affected={} ranAt={}", EXPIRE_COUNTER_PROPOSALS, result.affected, result.ranAt)
        return result.toResponse(EXPIRE_COUNTER_PROPOSALS)
    }

    @PostMapping("/$EXPIRE_PENDING_REQUESTS")
    @Operation(
        operationId = "expirePendingRequests",
        summary = "Expire the pending requests that are due (CU-15, RF-48, RN-19, RN-21)",
        description = "Every pending make-up request whose target lesson has started is cancelled as expired. The entitlement is not consumed. Idempotent: a second run changes nothing.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The run finished; affected is the number of requests it expired"),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated: the service token is missing or wrong",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy for at least one student; the others were applied and the timer runs it again",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun expirePendingRequests(): JobRunResponse {
        val result = expireMakeupRequests.expirePendingRequests()
        // After the use case, so after the commit: the line only says a run that really happened (RNF-18).
        log.info("job={} affected={} ranAt={}", EXPIRE_PENDING_REQUESTS, result.affected, result.ranAt)
        return result.toResponse(EXPIRE_PENDING_REQUESTS)
    }

    @PostMapping("/$EXPIRE_ABSENCES")
    @Operation(
        operationId = "expireAbsences",
        summary = "Expire the absences whose request window passed (CU-14, RF-60, RN-14, RN-21)",
        description = "Every recoverable absence past its request deadline, with no open request or scheduled make-up, becomes not recoverable. Idempotent: a second run changes nothing.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The run finished; affected is the number of absences it expired"),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated: the service token is missing or wrong",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy for at least one student; the others were applied and the timer runs it again",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun expireAbsences(): JobRunResponse {
        val result = expireAbsences.expire()
        // After the use case, so after the commit: the line only says a run that really happened (RNF-18).
        log.info("job={} affected={} ranAt={}", EXPIRE_ABSENCES, result.affected, result.ranAt)
        return result.toResponse(EXPIRE_ABSENCES)
    }

    @PostMapping("/$EXTEND_ROLLING_WINDOW")
    @Operation(
        operationId = "extendRollingWindow",
        summary = "Extend the rolling window of fixed bookings (RF-64, RN-21, D-35)",
        description = "Creates the fixed bookings that every active monthly student with a fixed slot is missing up to the window end. Idempotent: a second run creates nothing.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The run finished; affected is the number of bookings it created"),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated: the service token is missing or wrong",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy; the timer runs it again",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun extendRollingWindow(): JobRunResponse {
        val result = extendFixedBookingWindow.extend()
        // After the use case, so after the commit: the line only says a run that really happened (RNF-18).
        log.info("job={} affected={} ranAt={}", EXTEND_ROLLING_WINDOW, result.affected, result.ranAt)
        return result.toResponse(EXTEND_ROLLING_WINDOW)
    }

    @PostMapping("/$CLOSE_INTERRUPTED_AI_CALLS")
    @Operation(
        operationId = "closeInterruptedAiCalls",
        summary = "Close the assistant queries that were interrupted (RF-68, RN-21)",
        description = "Every query in progress for more than 2 minutes becomes a provider failure. Idempotent: a second run changes nothing.",
    )
    @ApiResponses(
        ApiResponse(responseCode = "200", description = "The run finished; affected is the number of queries it closed"),
        ApiResponse(
            responseCode = "401",
            description = "not_authenticated: the service token is missing or wrong",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
        ApiResponse(
            responseCode = "503",
            description = "service_busy: the database was busy; the timer runs it again",
            content = [Content(schema = Schema(implementation = ErrorResponse::class))],
        ),
    )
    fun closeInterruptedAiCalls(): JobRunResponse {
        val result = closeInterruptedAiCalls.close()
        // After the use case, so after the commit: the line only says a run that really happened (RNF-18).
        log.info("job={} affected={} ranAt={}", CLOSE_INTERRUPTED_AI_CALLS, result.affected, result.ranAt)
        return result.toResponse(CLOSE_INTERRUPTED_AI_CALLS)
    }
}
