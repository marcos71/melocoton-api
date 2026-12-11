package ar.melocoton.schema

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.catchThrowable
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.SQLException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.UUID

/** PostgreSQL SQL states the schema tests expect. */
object SqlState {
    const val CHECK_VIOLATION = "23514"
    const val UNIQUE_VIOLATION = "23505"
    const val INSUFFICIENT_PRIVILEGE = "42501"
}

/** Runs [block] and asserts it failed in the database with [sqlState]. */
fun assertFailsWithSqlState(sqlState: String, block: () -> Unit) {
    val error = catchThrowable(block)
    assertThat(error).describedAs("the statement should have been rejected").isNotNull
    val sqlError = requireNotNull(generateSequence(error) { it.cause }.filterIsInstance<SQLException>().firstOrNull()) {
        "Expected a database error, got: $error"
    }
    assertThat(sqlError.sqlState).describedAs(sqlError.message).isEqualTo(sqlState)
}

/** When the fixtures' creation events happened: before any instant of the fixed test clock, so later events sort after them. */
private val CREATION_EVENT_AT: OffsetDateTime = OffsetDateTime.parse("2026-01-01T00:00:00Z")

/** Inserts minimal valid rows, as the API role, so each test only varies what it checks. */
class SchemaFixtures(private val jdbc: JdbcTemplate) {

    private fun id(sql: String, vararg args: Any?): Long = jdbc.queryForObject(sql, Long::class.java, *args)!!

    fun user(role: String = "STUDENT", email: String = "${UUID.randomUUID()}@test.local"): Long = id(
        "INSERT INTO app_user (name, email, password_hash, role, phone) VALUES ('Test', ?, 'hash', ?, '1100000000') RETURNING id",
        email, role,
    )

    fun slot(): Long = id(
        "INSERT INTO slot (day_of_week, start_time, end_time) VALUES (2, '18:00', '20:00') RETURNING id",
    )

    fun monthlyStudent(slotId: Long? = null, startDate: LocalDate = LocalDate.of(2026, 3, 1)): Long {
        val userId = user()
        jdbc.update(
            "INSERT INTO student (user_id, enrollment_type, fixed_slot_id, monthly_start_date) VALUES (?, 'MONTHLY', ?, ?)",
            userId, slotId, startDate,
        )
        return userId
    }

    fun dropInStudent(): Long {
        val userId = user()
        jdbc.update("INSERT INTO student (user_id, enrollment_type) VALUES (?, 'DROP_IN')", userId)
        return userId
    }

    fun booking(
        studentId: Long,
        slotId: Long,
        type: String = "FIXED",
        status: String = "SCHEDULED",
        originalBookingId: Long? = null,
        cancellationReason: String? = null,
        date: LocalDate = LocalDate.of(2026, 12, 1),
        lateCancellation: Boolean = false,
    ): Long = id(
        """INSERT INTO booking (student_id, slot_id, lesson_date, type, status, original_booking_id, cancellation_reason, late_cancellation)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
        studentId, slotId, date, type, status, originalBookingId, cancellationReason, lateCancellation,
    )

    /** A lesson closed by the workshop (RF-51). Its author is a new lead teacher unless [createdBy] is given. */
    fun lessonClosure(
        slotId: Long,
        date: LocalDate,
        reason: String = "Feriado",
        createdBy: Long = user("LEAD_TEACHER"),
    ): Long = id(
        "INSERT INTO lesson_closure (slot_id, lesson_date, reason, created_by, created_at) VALUES (?, ?, ?, ?, now()) RETURNING id",
        slotId, date, reason, createdBy,
    )

    fun makeupRequest(
        studentId: Long,
        originalBookingId: Long,
        slotId: Long,
        status: String = "PENDING",
        targetDate: LocalDate = LocalDate.of(2026, 12, 15),
        makeupBookingId: Long? = null,
        proposedSlotId: Long? = null,
        proposedDate: LocalDate? = null,
        expiresAt: OffsetDateTime? = null,
        createdAt: OffsetDateTime = OffsetDateTime.now(),
    ): Long = id(
        """INSERT INTO makeup_request (student_id, status, created_by, created_at, original_booking_id, target_slot_id, target_date,
                                       makeup_booking_id, proposed_slot_id, proposed_date, expires_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING id""",
        studentId, status, studentId, createdAt, originalBookingId, slotId, targetDate,
        makeupBookingId, proposedSlotId, proposedDate, expiresAt,
    )

    /**
     * An audit row that closes a monthly span (DI-111): a withdrawal, or a change to drop-in when [enrollmentChange] is true.
     * Insert-only, so a test that needs it runs in a transaction that is rolled back.
     */
    fun closedSpan(studentId: Long, start: LocalDate, end: LocalDate, enrollmentChange: Boolean = false) {
        jdbc.update(
            """INSERT INTO student_audit (student_id, event, occurred_at, user_id, enrollment_type, closed_span_start, closed_span_end)
               VALUES (?, ?, now(), ?, ?, ?, ?)""",
            studentId, if (enrollmentChange) "ENROLLMENT_CHANGE" else "WITHDRAWAL", user("LEAD_TEACHER"),
            if (enrollmentChange) "DROP_IN" else null, start, end,
        )
    }

    /** The default name is unique, so tests do not hit the repeated-name rule (DI-26). */
    fun piece(
        studentId: Long,
        status: String = "IN_PROGRESS",
        name: String = "Bowl ${UUID.randomUUID()}",
        withCreationEvent: Boolean = false,
    ): Long {
        val pieceId = id(
            "INSERT INTO piece (student_id, name, status, created_at) VALUES (?, ?, ?, now()) RETURNING id",
            studentId, name, status,
        )
        if (withCreationEvent) {
            jdbc.update(
                """INSERT INTO piece_status_history (piece_id, new_status, event_type, occurred_at, user_id, operation_id)
                   VALUES (?, 'IN_PROGRESS', 'CREATED', ?, ?, gen_random_uuid())""",
                pieceId, CREATION_EVENT_AT, studentId,
            )
        }
        return pieceId
    }

    fun monthlyPayment(studentId: Long, recordedBy: Long): Long = id(
        """INSERT INTO payment (student_id, concept, period, amount, paid_on, method, recorded_by, recorded_at)
           VALUES (?, 'MONTHLY_FEE', '2026-11-01', 45000, '2026-11-05', 'CASH', ?, now()) RETURNING id""",
        studentId, recordedBy,
    )

    /** A monthly fee for [period] (any day of the month; stored as its first day), recorded by a new teacher. */
    fun monthlyFeePayment(studentId: Long, period: YearMonth): Long = id(
        """INSERT INTO payment (student_id, concept, period, amount, paid_on, method, recorded_by, recorded_at)
           VALUES (?, 'MONTHLY_FEE', ?, 45000, ?, 'CASH', ?, now()) RETURNING id""",
        studentId, period.atDay(1), period.atDay(5), user("LEAD_TEACHER"),
    )
}
