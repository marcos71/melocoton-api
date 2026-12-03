package ar.melocoton.bookings.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.bookings.domain.AttendanceMark
import ar.melocoton.bookings.domain.AttendanceWindowClosed
import ar.melocoton.bookings.domain.BookingStatus
import ar.melocoton.bookings.domain.BookingStatusConflict
import ar.melocoton.bookings.domain.effectiveStatus
import ar.melocoton.jobs.application.CloseAttendance
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.WorkshopTime
import ar.melocoton.slots.application.port.SlotRepository
import ar.melocoton.students.application.port.StudentRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Attendance under concurrency, as in production: each call commits on its own, so the test is not wrapped in a
 * test transaction. The use cases are built by hand with explicit clocks (the race crosses 23:59) over the real
 * adapters, and each call runs in its own transaction. The lessons are in 2007, so the close only touches
 * this test's rows. The slot of the fixtures starts at 18:00, so Presente is allowed at 23:58.
 */
@SpringBootTest
class RecordAttendanceConcurrencyTest(
    @Autowired private val slots: SlotRepository,
    @Autowired private val bookings: BookingRepository,
    @Autowired private val students: StudentRepository,
    @Autowired private val transactions: PlatformTransactionManager,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val lessonDate = LocalDate.of(2007, 5, 10)
    private val beforeClose = clockAt(LocalTime.of(23, 58, 59))
    private val atClose = clockAt(LocalTime.of(23, 59))

    private fun clockAt(time: LocalTime): Clock =
        Clock.fixed(LocalDateTime.of(lessonDate, time).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)

    private fun nextDayAt10() = Clock.fixed(
        LocalDateTime.of(lessonDate.plusDays(1), LocalTime.of(10, 0)).atZone(WorkshopTime.ZONE).toInstant(),
        WorkshopTime.ZONE,
    )

    private fun lateUseCase(clock: Clock) = RecordLateAttendance(students, bookings, clock)

    private fun inTransaction(block: () -> Unit) {
        TransactionTemplate(transactions).execute { block() }
    }

    private fun recordUseCase(clock: Clock) = RecordAttendance(students, slots, bookings, clock)

    private fun closeUseCase(clock: Clock) = CloseAttendance(bookings, clock)

    /** Runs the [tasks] at the same moment, each on its own thread and transaction. */
    private fun concurrently(tasks: List<() -> Unit>): List<Result<Unit>> {
        val barrier = CyclicBarrier(tasks.size)
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            return tasks.map { task ->
                pool.submit<Result<Unit>> {
                    barrier.await()
                    runCatching { inTransaction(task) }
                }
            }.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdown()
        }
    }

    private fun storedStatus(bookingId: Long): BookingStatus = BookingStatus.valueOf(
        jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, bookingId)!!,
    )

    private fun recorderOf(bookingId: Long): Long? = jdbc.queryForObject(
        "SELECT attendance_recorded_by FROM booking WHERE id = ?", Long::class.javaObjectType, bookingId,
    )

    private fun <T> withBooking(status: String = "SCHEDULED", block: (slotId: Long, bookingId: Long) -> T): T {
        val slotId = fixtures.slot()
        try {
            val bookingId = fixtures.booking(fixtures.monthlyStudent(slotId), slotId, status = status, date = lessonDate)
            return block(slotId, bookingId)
        } finally {
            jdbc.update("UPDATE slot SET active = false WHERE id = ?", slotId)
        }
    }

    @Test
    fun `RF49_twoTeachersMarkTheSameBooking`() {
        repeat(5) {
            withBooking { _, bookingId ->
                val present = fixtures.user("LEAD_TEACHER")
                val absent = fixtures.user("ASSISTANT_TEACHER")
                val use = recordUseCase(beforeClose)

                val outcomes = concurrently(
                    listOf(
                        { use.record(bookingId, AttendanceMark.PRESENT, present) },
                        { use.record(bookingId, AttendanceMark.ABSENT, absent) },
                    ),
                )

                assertThat(outcomes).describedAs("outcomes: %s", outcomes).allSatisfy { assertThat(it.isSuccess).isTrue() }
                val expectedRecorder = when (storedStatus(bookingId)) {
                    BookingStatus.PRESENT -> present
                    BookingStatus.ABSENT_RECOVERABLE -> absent
                    else -> error("Unexpected final status ${storedStatus(bookingId)}")
                }
                assertThat(recorderOf(bookingId)).isEqualTo(expectedRecorder)
            }
        }
    }

    @Test
    fun `RF59_attendanceAndCloseRace`() {
        repeat(5) {
            withBooking { _, bookingId ->
                val teacher = fixtures.user("LEAD_TEACHER")

                val (recordOutcome, closeOutcome) = concurrently(
                    listOf(
                        { recordUseCase(beforeClose).record(bookingId, AttendanceMark.PRESENT, teacher) },
                        { closeUseCase(atClose).close() },
                    ),
                )

                assertThat(closeOutcome.exceptionOrNull()).describedAs("close: %s", closeOutcome).isNull()
                assertThat(storedStatus(bookingId)).isIn(BookingStatus.PRESENT, BookingStatus.UNRECORDED)
                if (recordOutcome.isFailure) {
                    assertThat(recordOutcome.exceptionOrNull())
                        .describedAs("record: %s", recordOutcome)
                        .isInstanceOfAny(BookingStatusConflict::class.java, AttendanceWindowClosed::class.java)
                    assertThat(storedStatus(bookingId)).isEqualTo(BookingStatus.UNRECORDED)
                } else {
                    assertThat(storedStatus(bookingId)).isEqualTo(BookingStatus.PRESENT)
                }
            }
        }
    }

    @Test
    fun `DI106_twoLateMarksAtOnce`() {
        repeat(5) {
            withBooking(status = "UNRECORDED") { _, bookingId ->
                val lead = fixtures.user("LEAD_TEACHER")
                val assistant = fixtures.user("ASSISTANT_TEACHER")
                val use = lateUseCase(nextDayAt10())

                val outcomes = concurrently(
                    listOf(
                        { use.record(bookingId, AttendanceMark.PRESENT, lead) },
                        { use.record(bookingId, AttendanceMark.ABSENT, assistant) },
                    ),
                )

                assertThat(outcomes.count { it.isSuccess }).describedAs("outcomes: %s", outcomes).isEqualTo(1)
                val loser = outcomes.single { it.isFailure }.exceptionOrNull()
                assertThat(loser).isInstanceOf(BookingStatusConflict::class.java)
                val expectedRecorder = when (storedStatus(bookingId)) {
                    BookingStatus.PRESENT -> lead
                    BookingStatus.ABSENT_RECOVERABLE -> assistant
                    else -> error("Unexpected final status ${storedStatus(bookingId)}")
                }
                assertThat(recorderOf(bookingId)).isEqualTo(expectedRecorder)
            }
        }
    }

    @Test
    fun `DI106_lateMarkAndCloseRace`() {
        repeat(5) {
            withBooking { _, bookingId ->
                val teacher = fixtures.user("LEAD_TEACHER")
                val lateClock = clockAt(LocalTime.of(23, 59, 30))

                val outcomes = concurrently(
                    listOf(
                        { lateUseCase(lateClock).record(bookingId, AttendanceMark.PRESENT, teacher); Unit },
                        { closeUseCase(lateClock).close(); Unit },
                    ),
                )

                assertThat(outcomes).describedAs("outcomes: %s", outcomes).allSatisfy { assertThat(it.isSuccess).isTrue() }
                assertThat(storedStatus(bookingId)).isEqualTo(BookingStatus.PRESENT)
                assertThat(recorderOf(bookingId)).isEqualTo(teacher)
            }
        }
    }
}
