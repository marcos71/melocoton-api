package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.LessonClosureRepository
import ar.melocoton.bookings.domain.LessonAlreadyClosed
import ar.melocoton.bookings.domain.LessonClosure
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.bookings.domain.NewLessonClosure
import ar.melocoton.shared.infrastructure.persistence.violatesUniqueIndex
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowMapper
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** Adapter of [LessonClosureRepository]: plain SQL, because a closure is never modified and has no behaviour of its own. */
@Repository
class LessonClosureRepositoryJdbc(private val jdbc: JdbcTemplate) : LessonClosureRepository {

    override fun create(closure: NewLessonClosure): LessonClosure {
        val id = try {
            jdbc.queryForObject(
                "INSERT INTO lesson_closure (slot_id, lesson_date, reason, created_by, created_at) VALUES (?, ?, ?, ?, ?) RETURNING id",
                Long::class.java,
                closure.slotId, closure.lessonDate, closure.reason, closure.createdBy,
                OffsetDateTime.ofInstant(closure.createdAt, ZoneOffset.UTC),
            )
        } catch (e: DataIntegrityViolationException) {
            if (e.violatesUniqueIndex(UNIQUE_LESSON)) throw LessonAlreadyClosed()
            throw e
        }
        return LessonClosure(
            checkNotNull(id), closure.slotId, closure.lessonDate, closure.reason, closure.createdBy, closure.createdAt,
        )
    }

    override fun exists(slotId: Long, lessonDate: LocalDate): Boolean = jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM lesson_closure WHERE slot_id = ? AND lesson_date = ?)",
        Boolean::class.java, slotId, lessonDate,
    ) == true

    override fun find(slotId: Long, lessonDate: LocalDate): LessonClosure? = jdbc.query(
        "SELECT $CLOSURE_COLUMNS FROM lesson_closure WHERE slot_id = ? AND lesson_date = ?",
        CLOSURE_ROW,
        slotId, lessonDate,
    ).firstOrNull()

    override fun findByLessons(lessons: Collection<LessonKey>): Map<LessonKey, LessonClosure> {
        if (lessons.isEmpty()) return emptyMap()
        val placeholders = lessons.joinToString(",") { "(?, ?)" }
        val args: List<Any> = lessons.flatMap { listOf(it.slotId, it.lessonDate) }
        return jdbc.query(
            "SELECT $CLOSURE_COLUMNS FROM lesson_closure WHERE (slot_id, lesson_date) IN ($placeholders)",
            CLOSURE_ROW,
            *args.toTypedArray(),
        ).associateBy { LessonKey(it.slotId, it.lessonDate) }
    }

    override fun findClosedDates(slotId: Long, from: LocalDate, to: LocalDate): Set<LocalDate> = jdbc.query(
        "SELECT lesson_date FROM lesson_closure WHERE slot_id = ? AND lesson_date BETWEEN ? AND ?",
        { rs, _ -> rs.getObject("lesson_date", LocalDate::class.java) },
        slotId, from, to,
    ).toSet()

    override fun findClosedLessons(slotIds: Collection<Long>, from: LocalDate, to: LocalDate?): Set<LessonKey> {
        if (slotIds.isEmpty()) return emptySet()
        val placeholders = slotIds.joinToString(",") { "?" }
        val upperBound = if (to != null) " AND lesson_date <= ?" else ""
        val args: List<Any> = slotIds.toList() + from + listOfNotNull(to)
        return jdbc.query(
            "SELECT slot_id, lesson_date FROM lesson_closure WHERE slot_id IN ($placeholders) AND lesson_date >= ?$upperBound",
            { rs, _ -> LessonKey(rs.getLong("slot_id"), rs.getObject("lesson_date", LocalDate::class.java)) },
            *args.toTypedArray(),
        ).toSet()
    }

    private companion object {
        const val UNIQUE_LESSON = "lesson_closure_slot_id_lesson_date_key"
        const val CLOSURE_COLUMNS = "id, slot_id, lesson_date, reason, created_by, created_at"

        val CLOSURE_ROW = RowMapper { rs, _ ->
            LessonClosure(
                id = rs.getLong("id"),
                slotId = rs.getLong("slot_id"),
                lessonDate = rs.getObject("lesson_date", LocalDate::class.java),
                reason = rs.getString("reason"),
                createdBy = rs.getLong("created_by"),
                createdAt = rs.getObject("created_at", OffsetDateTime::class.java).toInstant(),
            )
        }
    }
}
