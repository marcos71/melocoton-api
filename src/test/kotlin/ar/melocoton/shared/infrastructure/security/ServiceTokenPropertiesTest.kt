package ar.melocoton.shared.infrastructure.security

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ServiceTokenPropertiesTest {

    @Test
    fun `D55_aTokenShorterThan32CharactersIsRejected`() {
        assertThatThrownBy { ServiceTokenProperties("a".repeat(31)) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("at least 32 characters")
    }

    @Test
    fun `D55_aTokenOfExactly32CharactersIsAccepted`() {
        assertThat(ServiceTokenProperties("a".repeat(32)).serviceToken).hasSize(32)
    }

    @Test
    fun `D55_toStringDoesNotRevealTheToken`() {
        val token = "s3cret-".repeat(5)

        assertThat(ServiceTokenProperties(token).toString()).doesNotContain(token)
    }
}
