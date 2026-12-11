package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.AlreadyBooked
import ar.melocoton.bookings.domain.Booking
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import ar.melocoton.bookings.domain.ExistingBooking
import ar.melocoton.bookings.domain.LessonKey
import ar.melocoton.bookings.domain.MakeupRecord
import ar.melocoton.bookings.domain.isExceptionalOriginal
import ar.melocoton.shared.infrastructure.persistence.violatesUniqueIndex
import jakarta.persistence.EntityManager
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.LocalDate
import java.time.YearMonth

/**
 * Adapter of [BookingRepository]. Entity reads and single-row writes go through JPA; the bulk
 * writes (fixed bookings with ON CONFLICT, cancelling a student's fixed bookings, closing attendance) are plain SQL.
 * JDBC and JPA share the transaction and the connection of the use case.
 */
@Repository
class BookingRepositoryJpa(
    private val jpa: BookingJpaRepository,
    private val jdbc: JdbcTemplate,
    private val entityManager: EntityManager,
) : BookingRepository {

    override fun occupancyByLessonDate(slotId: Long, fromDate: LocalDate): Map<LocalDate, Int> =
        jpa.countByLessonDate(slotId, fromDate, BookingStatus.OCCUPYING)
            .associate { it.lessonDate to it.occupancy.toInt() }

    override fun occupancyByLessonDate(slotIds: Collection<Long>, fromDate: LocalDate): Map<Long, Map<LocalDate, Int>> =
        if (slotIds.isEmpty()) {
            emptyMap()
        } else {
            jpa.countByLessonDateForSlots(slotIds, fromDate, BookingStatus.OCCUPYING)
                .groupBy({ it.slotId }, { it.lessonDate to it.occupancy.toInt() })
                .mapValues { (_, lessons) -> lessons.toMap() }
        }

    override fun occupancyInRange(slotIds: Collection<Long>, fromDate: LocalDate, toDate: LocalDate): Map<LessonKey, Int> =
        if (slotIds.isEmpty()) {
            emptyMap()
        } else {
            jpa.countInRange(slotIds, fromDate, toDate, BookingStatus.OCCUPYING)
                .associate { LessonKey(it.slotId, it.lessonDate) to it.occupancy.toInt() }
        }

    override fun occupancyOn(slotId: Long, lessonDate: LocalDate): Int =
        jpa.countOccupied(slotId, lessonDate, BookingStatus.OCCUPYING).toInt()

    override fun existsForSlot(slotId: Long): Boolean = jpa.existsBySlotId(slotId)

    override fun slotIdsWithBookings(slotIds: Collection<Long>): Set<Long> =
        if (slotIds.isEmpty()) emptySet() else jpa.findSlotIdsWithBookings(slotIds).toSet()

    override fun existingStudentBookings(
        studentId: Long,
        slotId: Long,
        fromDate: LocalDate,
        toDate: LocalDate,
    ): List<ExistingBooking> =
        jpa.findStudentBookings(studentId, slotId, fromDate, toDate)
            .map { ExistingBooking(it.lessonDate, it.status, it.cancellationReason) }

    override fun createDropIn(studentId: Long, slotId: Long, lessonDate: LocalDate): Booking =
        createScheduled(studentId, slotId, lessonDate, BookingType.DROP_IN, originalBookingId = null)

    override fun createMakeup(studentId: Long, slotId: Long, lessonDate: LocalDate, originalBookingId: Long): Booking =
        createScheduled(studentId, slotId, lessonDate, BookingType.MAKEUP, originalBookingId)

    override fun findMakeupRecords(studentId: Long): List<MakeupRecord> = jdbc.query(
        """SELECT m.id, m.original_booking_id, o.lesson_date AS original_lesson_date, m.lesson_date, m.status,
                  m.late_cancellation, o.type AS original_type, o.cancellation_reason AS original_cancellation_reason
           FROM booking m
           JOIN booking o ON o.id = m.original_booking_id
           WHERE m.student_id = ? AND m.type = ?""",
        { rs, _ ->
            MakeupRecord(
                bookingId = rs.getLong("id"),
                originalBookingId = rs.getLong("original_booking_id"),
                originalLessonDate = rs.getObject("original_lesson_date", LocalDate::class.java),
                lessonDate = rs.getObject("lesson_date", LocalDate::class.java),
                status = BookingStatus.valueOf(rs.getString("status")),
                lateCancellation = rs.getBoolean("late_cancellation"),
                exceptional = isExceptionalOriginal(
                    BookingType.valueOf(rs.getString("original_type")),
                    rs.getString("original_cancellation_reason")?.let(CancellationReason::valueOf),
                ),
            )
        },
        studentId, BookingType.MAKEUP.name,
    )

    override fun findRecoverableAbsences(studentId: Long): List<Booking> =
        jpa.findByStudentIdAndTypeAndStatus(studentId, BookingType.FIXED, BookingStatus.ABSENT_RECOVERABLE)
            .map { it.toDomain() }

    override fun findExceptionalOriginals(studentId: Long): List<Booking> =
        jpa.findByStudentIdAndTypeAndStatusAndCancellationReason(
            studentId, BookingType.FIXED, BookingStatus.CANCELLED, CancellationReason.WORKSHOP_CLOSURE,
        ).map { it.toDomain() }

    override fun findStudentIdsWithRecoverableAbsences(before: LocalDate): Set<Long> =
        jpa.findStudentIdsOfAbsencesBefore(BookingType.FIXED, BookingStatus.ABSENT_RECOVERABLE, before).toSet()

    override fun lockRecoverableAbsences(studentId: Long): List<Booking> =
        jpa.lockOfStudentByStatus(studentId, BookingType.FIXED, BookingStatus.ABSENT_RECOVERABLE).map { it.toDomain() }

    override fun findFixedAbsences(studentId: Long): List<Booking> =
        jpa.findByStudentIdAndTypeAndStatusIn(
            studentId, BookingType.FIXED, listOf(BookingStatus.ABSENT_RECOVERABLE, BookingStatus.NOT_RECOVERABLE),
        ).map { it.toDomain() }

    override fun activeLessonDates(studentId: Long, fromDate: LocalDate, toDate: LocalDate): Set<LocalDate> =
        jpa.findLessonDates(studentId, fromDate, toDate, ACTIVE_STATUSES).toSet()

    override fun insertFixedIfAbsent(studentId: Long, slotId: Long, lessonDates: Collection<LocalDate>): Int {
        if (lessonDates.isEmpty()) return 0
        // One multi-row statement: its update count is exact (a JDBC batch may report "no info" per row).
        return jdbc.update { connection ->
            val dates = lessonDates.sorted().map { java.sql.Date.valueOf(it) }.toTypedArray()
            connection.prepareStatement(
                """INSERT INTO booking (student_id, slot_id, lesson_date, type, status)
                   SELECT ?, ?, d, 'FIXED', 'SCHEDULED' FROM unnest(?::date[]) AS d
                   ON CONFLICT (student_id, slot_id, lesson_date) WHERE status <> 'CANCELLED' DO NOTHING""",
            ).apply {
                setLong(1, studentId)
                setLong(2, slotId)
                setArray(3, connection.createArrayOf("date", dates))
            }
        }
    }

    override fun cancelScheduledFixed(studentId: Long, slotId: Long, fromDate: LocalDate, reason: CancellationReason): Int =
        jdbc.update(
            """UPDATE booking SET status = 'CANCELLED', cancellation_reason = ?
               WHERE student_id = ? AND slot_id = ? AND type = 'FIXED' AND status = 'SCHEDULED' AND lesson_date >= ?""",
            reason.name, studentId, slotId, fromDate,
        )

    override fun markUnrecorded(lastClosedDate: LocalDate): Int =
        // Locking in id order keeps two runs, or a run and an attendance write, from deadlocking. The status
        // predicate is re-checked after a wait (READ COMMITTED), so a row just marked present is skipped.
        // The recorder stays null: the pair check requires both or neither, and nobody recorded this.
        jdbc.update(
            """UPDATE booking SET status = ? WHERE id IN (
                   SELECT id FROM booking WHERE status = ? AND lesson_date <= ? ORDER BY id FOR UPDATE)""",
            BookingStatus.UNRECORDED.name, BookingStatus.SCHEDULED.name, lastClosedDate,
        )

    override fun markNotRecoverableInMonth(studentId: Long, month: YearMonth): Int =
        // Same locking discipline as markUnrecorded: id order, and the status predicate is re-checked after a wait.
        jdbc.update(
            """UPDATE booking SET status = ? WHERE id IN (
                   SELECT id FROM booking
                   WHERE student_id = ? AND type = ? AND status = ? AND lesson_date >= ? AND lesson_date < ?
                   ORDER BY id FOR UPDATE)""",
            BookingStatus.NOT_RECOVERABLE.name, studentId, BookingType.FIXED.name,
            BookingStatus.ABSENT_RECOVERABLE.name, month.atDay(1), month.plusMonths(1).atDay(1),
        )

    override fun settleUnrecordedMakeups(): Int =
        // The month of an entitlement is the month of the absence a make-up makes up (RN-01), not of the make-up.
        // An exceptional make-up (D-36) has no month: its original is a FIXED booking cancelled by a closure.
        jdbc.update(
            """UPDATE booking SET status = ? WHERE id IN (
                   SELECT a.id FROM booking a
                   WHERE a.type = ? AND a.status = ?
                     AND EXISTS (
                         SELECT 1 FROM booking m
                         JOIN booking o ON o.id = m.original_booking_id
                         WHERE m.student_id = a.student_id AND m.type = ? AND m.status = ?
                           AND (o.type <> ? OR o.cancellation_reason IS DISTINCT FROM ?)
                           AND date_trunc('month', o.lesson_date) = date_trunc('month', a.lesson_date))
                   ORDER BY a.id FOR UPDATE OF a)""",
            BookingStatus.NOT_RECOVERABLE.name, BookingType.FIXED.name, BookingStatus.ABSENT_RECOVERABLE.name,
            BookingType.MAKEUP.name, BookingStatus.UNRECORDED.name,
            BookingType.FIXED.name, CancellationReason.WORKSHOP_CLOSURE.name,
        )

    // Detached on purpose: a managed copy would make a later lockById return this stale state instead of the
    // row as the lock wait left it, and the lock exists to read the winner's change (D-34).
    override fun findById(bookingId: Long): Booking? = jpa.findByIdOrNull(bookingId)?.let { entity ->
        entityManager.detach(entity)
        entity.toDomain()
    }

    override fun findScheduledSlotIds(studentId: Long, fromDate: LocalDate): Set<Long> =
        jpa.findSlotIdsOfStudent(studentId, BookingStatus.SCHEDULED, fromDate).toSet()

    override fun lockScheduledByStudent(studentId: Long, fromDate: LocalDate, types: Set<BookingType>): List<Booking> =
        if (types.isEmpty()) emptyList() else jpa.lockOfStudent(studentId, BookingStatus.SCHEDULED, fromDate, types).map { it.toDomain() }

    override fun findScheduledStudentIds(slotId: Long, fromDate: LocalDate): Set<Long> =
        jpa.findStudentIdsOfSlot(slotId, BookingStatus.SCHEDULED, fromDate).toSet()

    override fun lockScheduledBySlot(slotId: Long, fromDate: LocalDate, types: Set<BookingType>): List<Booking> =
        if (types.isEmpty()) emptyList() else jpa.lockOfSlot(slotId, BookingStatus.SCHEDULED, fromDate, types).map { it.toDomain() }

    override fun findScheduledStudentIdsOn(slotId: Long, lessonDate: LocalDate): Set<Long> =
        jpa.findStudentIdsOfLesson(slotId, BookingStatus.SCHEDULED, lessonDate).toSet()

    override fun lockScheduledByLesson(slotId: Long, lessonDate: LocalDate): List<Booking> =
        jpa.lockOfLesson(slotId, BookingStatus.SCHEDULED, lessonDate).map { it.toDomain() }

    override fun saveAll(bookings: Collection<Booking>) {
        bookings.forEach { booking ->
            val entity = checkNotNull(jpa.findByIdOrNull(booking.id)) { "Booking ${booking.id} disappeared" }
            entity.status = booking.status
            entity.cancellationReason = booking.cancellationReason
            entity.attendanceRecordedBy = booking.attendanceRecordedBy
            entity.attendanceRecordedAt = booking.attendanceRecordedAt
            entity.lateCancellation = booking.lateCancellation
        }
        jpa.flush()
    }

    override fun findSlotId(bookingId: Long): Long? = jpa.findSlotId(bookingId)

    override fun lockById(bookingId: Long): Booking? = jpa.lockById(bookingId)?.toDomain()

    override fun save(booking: Booking) {
        // The row is already loaded in the use case transaction. It is written right away, so the plain
        // SQL reads and bulk updates of this adapter and of others see the change.
        val entity = checkNotNull(jpa.findByIdOrNull(booking.id)) { "Booking ${booking.id} disappeared" }
        entity.status = booking.status
        entity.cancellationReason = booking.cancellationReason
        entity.attendanceRecordedBy = booking.attendanceRecordedBy
        entity.attendanceRecordedAt = booking.attendanceRecordedAt
        entity.lateCancellation = booking.lateCancellation
        jpa.flush()
    }

    private fun createScheduled(
        studentId: Long,
        slotId: Long,
        lessonDate: LocalDate,
        type: BookingType,
        originalBookingId: Long?,
    ): Booking {
        val entity = BookingEntity(
            studentId = studentId,
            slotId = slotId,
            lessonDate = lessonDate,
            type = type,
            status = BookingStatus.SCHEDULED,
            originalBookingId = originalBookingId,
            cancellationReason = null,
            attendanceRecordedBy = null,
            attendanceRecordedAt = null,
        )
        try {
            return jpa.saveAndFlush(entity).toDomain()
        } catch (e: DataIntegrityViolationException) {
            // The code checks first; the unique index is the last barrier (DI-41).
            if (e.violatesUniqueIndex(ACTIVE_BOOKING_INDEX)) throw AlreadyBooked()
            throw e
        }
    }

    private companion object {
        const val ACTIVE_BOOKING_INDEX = "booking_student_slot_date_active_ux"
        val ACTIVE_STATUSES = listOf(BookingStatus.SCHEDULED, BookingStatus.PRESENT)
    }
}
