package ar.melocoton.jobs.application

import ar.melocoton.bookings.application.port.BookingRepository
import ar.melocoton.schema.SchemaFixtures
import ar.melocoton.shared.domain.WorkshopTime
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
 * Two runs of the close at the same time, each in its own committed transaction as in production, so the
 * test is not wrapped in a test transaction. The lessons are in 2006, so only this test's rows are closed.
 */
@SpringBootTest
class CloseAttendanceConcurrencyTest(
    @Autowired private val bookings: BookingRepository,
    @Autowired private val transactions: PlatformTransactionManager,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)
    private val today = LocalDate.of(2006, 5, 10)
    private val clock: Clock =
        Clock.fixed(LocalDateTime.of(today, LocalTime.of(23, 59)).atZone(WorkshopTime.ZONE).toInstant(), WorkshopTime.ZONE)

    @Test
    fun `CP13_twoConcurrentRunsCloseEachBookingOnce`() {
        val slotId = fixtures.slot()
        try {
            val ids = (1..8).map { number ->
                fixtures.booking(fixtures.monthlyStudent(slotId), slotId, date = today.minusDays((number % 2).toLong()))
            }
            val runs = 2
            val barrier = CyclicBarrier(runs)
            val pool = Executors.newFixedThreadPool(runs)

            val outcomes = try {
                List(runs) {
                    pool.submit<Result<Int>> {
                        barrier.await()
                        runCatching {
                            TransactionTemplate(transactions).execute { CloseAttendance(bookings, clock).close().affected }!!
                        }
                    }
                }.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdown()
            }

            assertThat(outcomes).describedAs("outcomes: %s", outcomes).allSatisfy { assertThat(it.isSuccess).isTrue() }
            assertThat(outcomes.sumOf { it.getOrThrow() }).isEqualTo(ids.size)
            val statuses = ids.map { jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String::class.java, it) }
            assertThat(statuses).containsOnly("UNRECORDED")
        } finally {
            jdbc.update("UPDATE slot SET active = false WHERE id = ?", slotId)
        }
    }
}
