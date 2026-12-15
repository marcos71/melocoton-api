package ar.melocoton.assistant.domain

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class IdeaQueryTest {

    @Test
    fun `RF65_blankTextMeansNoText`() {
        assertThat(IdeaQuery.of("   ", 2).text).isNull()
        assertThat(IdeaQuery.of(null, 2).text).isNull()
    }

    @Test
    fun `RF65_textIsTrimmed`() {
        assertThat(IdeaQuery.of("  una taza  ", 2).text).isEqualTo("una taza")
    }

    @Test
    fun `RF65_queryOver300IsInvalidQuery`() {
        assertThat(IdeaQuery.of("a".repeat(300), 1).text).hasSize(300)
        assertThatThrownBy { IdeaQuery.of("a".repeat(301), 1) }
            .isInstanceOf(InvalidQuery::class.java)
            .hasMessage("La consulta puede tener hasta 300 caracteres.")
    }

    @Test
    fun `RF65_countOutsideOneToFiveIsInvalidQuery`() {
        assertThatThrownBy { IdeaQuery.of(null, 0) }.isInstanceOf(InvalidQuery::class.java)
        assertThatThrownBy { IdeaQuery.of(null, 6) }.isInstanceOf(InvalidQuery::class.java)
        assertThat(IdeaQuery.of(null, 1).count).isEqualTo(1)
        assertThat(IdeaQuery.of(null, 5).count).isEqualTo(5)
    }

    @Test
    fun `RF65_countDefaultsToThree`() {
        assertThat(IdeaQuery.of(null, null).count).isEqualTo(3)
    }
}
