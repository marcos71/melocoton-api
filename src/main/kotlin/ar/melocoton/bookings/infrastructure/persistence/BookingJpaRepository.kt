package ar.melocoton.bookings.infrastructure.persistence

import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingType
import ar.melocoton.bookings.domain.CancellationReason
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import java.time.LocalDate

interface BookingJpaRepository : JpaRepository<BookingEntity, Long> {

    // The statuses come from the domain (BookingStatus.OCCUPYING), so the rule is not repeated here.
    @Query(
        "SELECT b.lessonDate AS lessonDate, count(b) AS occupancy FROM BookingEntity b " +
            "WHERE b.slotId = :slotId AND b.lessonDate >= :fromDate AND b.status IN :statuses " +
            "GROUP BY b.lessonDate",
    )
    fun countByLessonDate(slotId: Long, fromDate: LocalDate, statuses: Collection<BookingStatus>): List<OccupancyRow>

    @Query(
        "SELECT b.slotId AS slotId, b.lessonDate AS lessonDate, count(b) AS occupancy FROM BookingEntity b " +
            "WHERE b.slotId IN :slotIds AND b.lessonDate >= :fromDate AND b.status IN :statuses " +
            "GROUP BY b.slotId, b.lessonDate",
    )
    fun countByLessonDateForSlots(
        slotIds: Collection<Long>,
        fromDate: LocalDate,
        statuses: Collection<BookingStatus>,
    ): List<SlotOccupancyRow>

    @Query(
        "SELECT b.slotId AS slotId, b.lessonDate AS lessonDate, count(b) AS occupancy FROM BookingEntity b " +
            "WHERE b.slotId IN :slotIds AND b.lessonDate BETWEEN :fromDate AND :toDate AND b.status IN :statuses " +
            "GROUP BY b.slotId, b.lessonDate",
    )
    fun countInRange(
        slotIds: Collection<Long>,
        fromDate: LocalDate,
        toDate: LocalDate,
        statuses: Collection<BookingStatus>,
    ): List<SlotOccupancyRow>

    @Query(
        "SELECT count(b) FROM BookingEntity b " +
            "WHERE b.slotId = :slotId AND b.lessonDate = :lessonDate AND b.status IN :statuses",
    )
    fun countOccupied(slotId: Long, lessonDate: LocalDate, statuses: Collection<BookingStatus>): Long

    fun existsBySlotId(slotId: Long): Boolean

    @Query("SELECT DISTINCT b.slotId FROM BookingEntity b WHERE b.slotId IN :slotIds")
    fun findSlotIdsWithBookings(slotIds: Collection<Long>): List<Long>

    // A projection (not the entities), so the answer always comes from the database and not from the persistence context.
    @Query(
        "SELECT b.lessonDate AS lessonDate, b.status AS status, b.cancellationReason AS cancellationReason " +
            "FROM BookingEntity b " +
            "WHERE b.studentId = :studentId AND b.slotId = :slotId AND b.lessonDate BETWEEN :fromDate AND :toDate",
    )
    fun findStudentBookings(studentId: Long, slotId: Long, fromDate: LocalDate, toDate: LocalDate): List<ExistingRow>

    fun findByStudentIdAndTypeAndStatus(studentId: Long, type: BookingType, status: BookingStatus): List<BookingEntity>

    fun findByStudentIdAndTypeAndStatusAndCancellationReason(
        studentId: Long,
        type: BookingType,
        status: BookingStatus,
        cancellationReason: CancellationReason,
    ): List<BookingEntity>

    fun findByStudentIdAndTypeAndStatusIn(studentId: Long, type: BookingType, statuses: Collection<BookingStatus>): List<BookingEntity>

    @Query(
        "SELECT DISTINCT b.lessonDate FROM BookingEntity b " +
            "WHERE b.studentId = :studentId AND b.lessonDate BETWEEN :fromDate AND :toDate AND b.status IN :statuses",
    )
    fun findLessonDates(
        studentId: Long,
        fromDate: LocalDate,
        toDate: LocalDate,
        statuses: Collection<BookingStatus>,
    ): List<LocalDate>

    @Query(
        "SELECT DISTINCT b.slotId FROM BookingEntity b " +
            "WHERE b.studentId = :studentId AND b.status = :status AND b.lessonDate >= :fromDate",
    )
    fun findSlotIdsOfStudent(studentId: Long, status: BookingStatus, fromDate: LocalDate): List<Long>

    @Query(
        "SELECT DISTINCT b.studentId FROM BookingEntity b " +
            "WHERE b.slotId = :slotId AND b.status = :status AND b.lessonDate >= :fromDate",
    )
    fun findStudentIdsOfSlot(slotId: Long, status: BookingStatus, fromDate: LocalDate): List<Long>

    @Query(
        "SELECT DISTINCT b.studentId FROM BookingEntity b " +
            "WHERE b.slotId = :slotId AND b.status = :status AND b.lessonDate = :lessonDate",
    )
    fun findStudentIdsOfLesson(slotId: Long, status: BookingStatus, lessonDate: LocalDate): List<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "SELECT b FROM BookingEntity b WHERE b.slotId = :slotId AND b.status = :status " +
            "AND b.lessonDate = :lessonDate ORDER BY b.id",
    )
    fun lockOfLesson(slotId: Long, status: BookingStatus, lessonDate: LocalDate): List<BookingEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "SELECT b FROM BookingEntity b WHERE b.studentId = :studentId AND b.status = :status " +
            "AND b.lessonDate >= :fromDate AND b.type IN :types ORDER BY b.id",
    )
    fun lockOfStudent(studentId: Long, status: BookingStatus, fromDate: LocalDate, types: Collection<BookingType>): List<BookingEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "SELECT b FROM BookingEntity b WHERE b.slotId = :slotId AND b.status = :status " +
            "AND b.lessonDate >= :fromDate AND b.type IN :types ORDER BY b.id",
    )
    fun lockOfSlot(slotId: Long, status: BookingStatus, fromDate: LocalDate, types: Collection<BookingType>): List<BookingEntity>

    @Query(
        "SELECT DISTINCT b.studentId FROM BookingEntity b " +
            "WHERE b.type = :type AND b.status = :status AND b.lessonDate < :before",
    )
    fun findStudentIdsOfAbsencesBefore(type: BookingType, status: BookingStatus, before: LocalDate): List<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM BookingEntity b WHERE b.studentId = :studentId AND b.type = :type AND b.status = :status ORDER BY b.id")
    fun lockOfStudentByStatus(studentId: Long, type: BookingType, status: BookingStatus): List<BookingEntity>

    @Query("SELECT b.slotId FROM BookingEntity b WHERE b.id = :id")
    fun findSlotId(id: Long): Long?

    // PESSIMISTIC_WRITE adds FOR UPDATE.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM BookingEntity b WHERE b.id = :id")
    fun lockById(id: Long): BookingEntity?
}

/** One row of the grouped occupancy query. */
interface OccupancyRow {
    val lessonDate: LocalDate
    val occupancy: Long
}

/** One row of the occupancy query over several slots. */
interface SlotOccupancyRow {
    val slotId: Long
    val lessonDate: LocalDate
    val occupancy: Long
}

/** One row of the student's bookings query. */
interface ExistingRow {
    val lessonDate: LocalDate
    val status: BookingStatus
    val cancellationReason: CancellationReason?
}
