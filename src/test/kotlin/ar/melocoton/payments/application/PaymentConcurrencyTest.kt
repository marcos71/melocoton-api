package ar.melocoton.payments.application

import ar.melocoton.bookings.FixedClockTestConfig
import ar.melocoton.payments.domain.PaymentConcept
import ar.melocoton.payments.domain.PaymentMethod
import ar.melocoton.payments.domain.PaymentRequest
import ar.melocoton.payments.domain.PossibleDuplicate
import ar.melocoton.schema.SchemaFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import java.time.LocalDate
import java.time.YearMonth
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Payments under concurrency, as in production: each call commits on its own, so this test is not wrapped in a
 * test transaction. The API role cannot delete, so the rows it creates stay (the test database is recreated on
 * every run, DI-19). The clock is fixed at 2026-11-19.
 */
// Same annotations as the other fixed-clock tests, so they share one Spring context (and one connection pool).
@SpringBootTest
@AutoConfigureMockMvc
@Import(FixedClockTestConfig::class)
class PaymentConcurrencyTest(
    @Autowired private val recordPayment: RecordPayment,
    @Autowired private val jdbc: JdbcTemplate,
) {
    private val fixtures = SchemaFixtures(jdbc)

    @Test
    fun `CU16_3a_twoSimultaneousPaymentsOfTheSameMonthRecordOnlyOneWithoutConfirmation`() {
        repeat(5) {
            val student = fixtures.monthlyStudent(startDate = LocalDate.of(2026, 10, 1))
            val teacher = fixtures.user("LEAD_TEACHER")
            val request = PaymentRequest(
                student, PaymentConcept.MONTHLY_FEE, YearMonth.of(2026, 11), null, 45000, LocalDate.of(2026, 11, 19), PaymentMethod.CASH,
            )
            val barrier = CyclicBarrier(2)
            val pool = Executors.newFixedThreadPool(2)

            val outcomes = try {
                List(2) {
                    pool.submit<Result<RecordedPayment>> {
                        barrier.await()
                        runCatching { recordPayment.record(request, confirmDuplicate = false, recordedBy = teacher) }
                    }
                }.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdown()
            }

            assertThat(outcomes.count { it.isSuccess }).describedAs("saved: %s", outcomes).isEqualTo(1)
            assertThat(outcomes.single { it.isFailure }.exceptionOrNull()).isInstanceOf(PossibleDuplicate::class.java)
            assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE student_id = ?", Int::class.java, student)).isEqualTo(1)
        }
    }
}
