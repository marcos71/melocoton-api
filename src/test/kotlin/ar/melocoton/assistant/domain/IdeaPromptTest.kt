package ar.melocoton.assistant.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IdeaPromptTest {

    @Test
    fun `CP28_promptKeepsTwentyPiecesAndCutsNameAndNotes`() {
        val pieces = List(25) { PromptPiece("n".repeat(150), "x".repeat(250), "En proceso") }

        val prompt = IdeaPrompt.of(pieces, IdeaQuery.of("algo", 2))

        assertThat(prompt.pieces).hasSize(20)
        assertThat(prompt.pieces).allSatisfy {
            assertThat(it.name).hasSize(100)
            assertThat(it.notes).hasSize(200)
        }
        assertThat(prompt.query).isEqualTo("algo")
        assertThat(prompt.count).isEqualTo(2)
    }

    @Test
    fun `CP28_promptAsksForFifteenPiecesWhichFitInTheCap`() {
        assertThat(IdeaPrompt.PROMPT_PIECES).isEqualTo(15)
        assertThat(IdeaPrompt.PROMPT_PIECES).isLessThanOrEqualTo(IdeaPrompt.MAX_PIECES)
    }

    @Test
    fun `RF66_promptKeepsNullNotesAndNoQuery`() {
        val prompt = IdeaPrompt.of(listOf(PromptPiece("Bowl", null, "Terminada")), IdeaQuery.of(null, null))

        assertThat(prompt.pieces.single().notes).isNull()
        assertThat(prompt.query).isNull()
    }
}
