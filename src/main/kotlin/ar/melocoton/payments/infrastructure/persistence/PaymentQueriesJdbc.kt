package ar.melocoton.payments.infrastructure.persistence

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.payments.application.port.DropInBookingPayment
import ar.melocoton.payments.application.port.Payer
import ar.melocoton.payments.application.port.PaymentCursor
import ar.melocoton.payments.application.port.PaymentFilter
import ar.melocoton.payments.application.port.PaymentListItem
import ar.melocoton.payments.application.port.PaymentPage
import ar.melocoton.payments.application.port.PaymentQueries
import ar.melocoton.payments.domain.MonthlyFeeAccount
import ar.melocoton.payments.domain.MonthlySpan
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import ar.melocoton.payments.domain.monthlySpansOf
import ar.melocoton.students.domain.EnrollmentType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth

/**
 * Adapter of [PaymentQueries]. It reads `student`, `app_user`, `booking` and `slot` read-only for the names
 * and dates a screen shows: coupling to those schemas, accepted for composed reads (DI-60).
 * The paid months and the closed spans of all the payers are read in one query each, never one per student.
 */
@Repository
class PaymentQueriesJdbc(private val jdbc: JdbcTemplate) : PaymentQueries {

    override fun findPayer(studentId: Long): Payer? =
        queryPayers("WHERE s.user_id = ?", listOf(studentId)).singleOrNull()

    override fun findMonthlyPayers(studentIds: Collection<Long>?): List<Payer> = when {
        studentIds == null -> queryPayers("WHERE s.enrollment_type = '${EnrollmentType.MONTHLY.name}' AND u.active", emptyList())
        studentIds.isEmpty() -> emptyList()
        else -> queryPayers(
            "WHERE s.enrollment_type = '${EnrollmentType.MONTHLY.name}' AND s.user_id IN (${placeholders(studentIds.size)})",
            studentIds.toList(),
        )
    }

    override fun findActivePayers(studentIds: Collection<Long>?): List<Payer> = when {
        studentIds == null -> queryPayers("WHERE u.active", emptyList())
        studentIds.isEmpty() -> emptyList()
        else -> queryPayers("WHERE u.active AND s.user_id IN (${placeholders(studentIds.size)})", studentIds.toList())
    }

    override fun findDropInBookings(studentId: Long): List<DropInBookingPayment> = jdbc.query(
        "$DROP_IN_SELECT WHERE b.student_id = ? AND b.type = '${BookingType.DROP_IN.name}' ORDER BY b.lesson_date, sl.start_time, b.id",
        dropInMapper,
        studentId,
    )

    override fun findDropInBooking(bookingId: Long, studentId: Long): DropInBookingPayment? = jdbc.query(
        "$DROP_IN_SELECT WHERE b.id = ? AND b.student_id = ? AND b.type = '${BookingType.DROP_IN.name}'",
        dropInMapper,
        bookingId,
        studentId,
    ).singleOrNull()

    override fun findPage(filter: PaymentFilter, after: PaymentCursor?, limit: Int): PaymentPage {
        val conditions = mutableListOf<String>()
        val args = mutableListOf<Any>()
        filter.studentId?.let {
            conditions += "p.student_id = ?"
            args += it
        }
        filter.concept?.let {
            conditions += "p.concept = ?"
            args += it.name
        }
        filter.period?.let {
            conditions += "p.period = ?"
            args += it.atDay(1)
        }
        after?.let {
            conditions += "(p.paid_on, p.id) < (?, ?)"
            args += it.paidOn
            args += it.id
        }
        args += limit + 1
        val where = if (conditions.isEmpty()) "" else "WHERE ${conditions.joinToString(" AND ")}"
        val rows = jdbc.query("$LIST_SELECT $where ORDER BY p.paid_on DESC, p.id DESC LIMIT ?", listItemMapper, *args.toTypedArray())
        val items = rows.take(limit)
        val next = items.lastOrNull()?.takeIf { rows.size > limit }?.let { PaymentCursor(it.paidOn, it.id) }
        return PaymentPage(items, next)
    }

    override fun findByStudent(studentId: Long): List<PaymentListItem> =
        jdbc.query("$LIST_SELECT WHERE p.student_id = ? ORDER BY p.paid_on DESC, p.id DESC", listItemMapper, studentId)

    private fun queryPayers(condition: String, args: List<Any>): List<Payer> {
        val rows = jdbc.query(
            """SELECT s.user_id, u.name, u.active, s.enrollment_type, s.monthly_start_date
               FROM student s JOIN app_user u ON u.id = s.user_id
               $condition
               ORDER BY lower(u.name), s.user_id""",
            { rs, _ -> PayerRow.from(rs) },
            *args.toTypedArray(),
        )
        if (rows.isEmpty()) return emptyList()
        val studentIds = rows.map { it.studentId }
        val paidByStudent = findPaidMonths(studentIds)
        val closedSpansByStudent = findClosedSpans(studentIds)
        return rows.map { it.toPayer(paidByStudent[it.studentId].orEmpty(), closedSpansByStudent[it.studentId].orEmpty()) }
    }

    /** The spans each student has closed, kept in the audit (DI-111), oldest first. */
    private fun findClosedSpans(studentIds: List<Long>): Map<Long, List<MonthlySpan>> {
        val spans = mutableMapOf<Long, MutableList<MonthlySpan>>()
        jdbc.query(
            """SELECT student_id, closed_span_start, closed_span_end FROM student_audit
               WHERE closed_span_start IS NOT NULL AND student_id IN (${placeholders(studentIds.size)})
               ORDER BY closed_span_start""",
            RowCallbackHandler { rs ->
                spans.getOrPut(rs.getLong("student_id")) { mutableListOf() }.add(
                    MonthlySpan(
                        start = rs.getObject("closed_span_start", LocalDate::class.java),
                        end = rs.getObject("closed_span_end", LocalDate::class.java),
                    ),
                )
            },
            *studentIds.toTypedArray(),
        )
        return spans
    }

    private fun findPaidMonths(studentIds: List<Long>): Map<Long, Set<YearMonth>> {
        val paid = mutableMapOf<Long, MutableSet<YearMonth>>()
        jdbc.query(
            """SELECT student_id, period FROM payment
               WHERE concept = '${PaymentConcept.MONTHLY_FEE.name}' AND student_id IN (${placeholders(studentIds.size)})""",
            RowCallbackHandler { rs ->
                paid.getOrPut(rs.getLong("student_id")) { mutableSetOf() }
                    .add(YearMonth.from(rs.getObject("period", LocalDate::class.java)))
            },
            *studentIds.toTypedArray(),
        )
        return paid
    }

    private fun placeholders(count: Int) = List(count) { "?" }.joinToString(", ")

    private val dropInMapper = RowMapper { rs, _ ->
        DropInBookingPayment(
            id = rs.getLong("id"),
            lessonDate = rs.getObject("lesson_date", LocalDate::class.java),
            startTime = rs.getObject("start_time", LocalTime::class.java),
            status = BookingStatus.valueOf(rs.getString("status")),
            prepaid = rs.getBoolean("prepaid"),
        )
    }

    private val listItemMapper = RowMapper { rs, _ ->
        PaymentListItem(
            id = rs.getLong("id"),
            studentId = rs.getLong("student_id"),
            studentName = rs.getString("student_name"),
            concept = PaymentConcept.valueOf(rs.getString("concept")),
            period = rs.getObject("period", LocalDate::class.java)?.let(YearMonth::from),
            bookingId = rs.getLong("booking_id").takeUnless { rs.wasNull() },
            lessonDate = rs.getObject("lesson_date", LocalDate::class.java),
            amount = rs.getInt("amount"),
            paidOn = rs.getObject("paid_on", LocalDate::class.java),
            method = PaymentMethod.valueOf(rs.getString("method")),
            recordedBy = rs.getLong("recorded_by"),
            recordedByName = rs.getString("recorded_by_name"),
            recordedAt = rs.getObject("recorded_at", OffsetDateTime::class.java).toInstant(),
        )
    }

    private data class PayerRow(
        val studentId: Long,
        val name: String,
        val active: Boolean,
        val enrollmentType: EnrollmentType,
        val monthlyStartDate: LocalDate?,
    ) {
        fun toPayer(paidPeriods: Set<YearMonth>, closedSpans: List<MonthlySpan>) = Payer(
            studentId = studentId,
            name = name,
            active = active,
            enrollmentType = enrollmentType,
            account = MonthlyFeeAccount(
                spans = monthlySpansOf(closedSpans, active, enrollmentType == EnrollmentType.MONTHLY, monthlyStartDate),
                paidPeriods = paidPeriods,
            ),
        )

        companion object {
            fun from(rs: ResultSet) = PayerRow(
                studentId = rs.getLong("user_id"),
                name = rs.getString("name"),
                active = rs.getBoolean("active"),
                enrollmentType = EnrollmentType.valueOf(rs.getString("enrollment_type")),
                monthlyStartDate = rs.getObject("monthly_start_date", LocalDate::class.java),
            )
        }
    }

    private companion object {
        val DROP_IN_SELECT =
            """SELECT b.id, b.lesson_date, sl.start_time, b.status,
                      EXISTS (SELECT 1 FROM payment p WHERE p.booking_id = b.id AND p.student_id = b.student_id
                              AND p.concept = '${PaymentConcept.DROP_IN_CLASS.name}') AS prepaid
               FROM booking b JOIN slot sl ON sl.id = b.slot_id"""

        const val LIST_SELECT =
            """SELECT p.id, p.student_id, su.name AS student_name, p.concept, p.period, p.booking_id, b.lesson_date,
                      p.amount, p.paid_on, p.method, p.recorded_by, ru.name AS recorded_by_name, p.recorded_at
               FROM payment p
               JOIN app_user su ON su.id = p.student_id
               JOIN app_user ru ON ru.id = p.recorded_by
               LEFT JOIN booking b ON b.id = p.booking_id"""
    }
}
