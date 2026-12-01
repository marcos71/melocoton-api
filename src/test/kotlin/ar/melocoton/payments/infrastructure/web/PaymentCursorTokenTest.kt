package ar.melocoton.payments.infrastructure.web

import ar.melocoton.payments.application.port.PaymentCursor
import ar.melocoton.payments.domain.InvalidPayment
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate

/** The opaque cursor and the page size of the payment list (DI-115), without Spring. */
class PaymentCursorTokenTest {

    @Test
    fun `DI115_aCursorRoundTrips`() {
        val cursor = PaymentCursor(LocalDate.of(2026, 11, 12), 42)

        assertThat(cursor.toToken().toPaymentCursor()).isEqualTo(cursor)
    }

    @ParameterizedTest
    @ValueSource(strings = ["garbage!", "", "eA", "MjAyNi0xMS0xMg", "bm90QURhdGV8NQ", "MjAyNi0xMS0xMnxhYmM", "MjAyNi0xMS0xMnww"])
    fun `DI115_aMalformedCursorIsAValidationError`(token: String) {
        assertThatThrownBy { token.toPaymentCursor() }.isInstanceOf(InvalidPayment::class.java)
    }

    @Test
    fun `DI115_thePageSizeDefaultsAndIsBounded`() {
        assertThat(null.toPageSize()).isEqualTo(50)
        assertThat(100.toPageSize()).isEqualTo(100)
        assertThatThrownBy { 0.toPageSize() }.isInstanceOf(InvalidPayment::class.java)
        assertThatThrownBy { 101.toPageSize() }.isInstanceOf(InvalidPayment::class.java)
    }
}
