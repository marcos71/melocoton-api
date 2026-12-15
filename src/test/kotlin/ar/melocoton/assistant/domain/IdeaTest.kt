package ar.melocoton.assistant.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class IdeaTest {
    private fun proposed(title: String? = "Cuenco", description: String? = "Un cuenco simple.", technique: String? = "PINCH") =
        ProposedIdea(title, description, technique)

    @Test
    fun `RF65_validAnswerKeepsTrimmedIdeas`() {
        val ideas = validateAnswer(listOf(proposed(title = "  Cuenco ", description = " Simple ")), count = 3)

        assertThat(ideas).containsExactly(Idea("Cuenco", "Simple", Technique.PINCH))
    }

    @Test
    fun `RF65_answerWithUnknownTechniqueIsInvalid`() {
        assertThat(validateAnswer(listOf(proposed(), proposed(technique = "TORNO")), count = 3)).isNull()
        assertThat(validateAnswer(listOf(proposed(technique = null)), count = 3)).isNull()
    }

    @Test
    fun `RF65_titleOver80IsInvalid`() {
        assertThat(validateAnswer(listOf(proposed(title = "a".repeat(81))), count = 3)).isNull()
        assertThat(validateAnswer(listOf(proposed(title = "a".repeat(80))), count = 3)).isNotNull()
    }

    @Test
    fun `RF65_descriptionOver300OrBlankIsInvalid`() {
        assertThat(validateAnswer(listOf(proposed(description = "a".repeat(301))), count = 3)).isNull()
        assertThat(validateAnswer(listOf(proposed(description = "  ")), count = 3)).isNull()
        assertThat(validateAnswer(listOf(proposed(title = null)), count = 3)).isNull()
    }

    @Test
    fun `RF65_extraIdeasAreDropped`() {
        val ideas = validateAnswer(List(5) { proposed(title = "Idea $it") }, count = 2)

        assertThat(ideas).extracting<String> { it.title }.containsExactly("Idea 0", "Idea 1")
    }

    @Test
    fun `RF65_emptyAnswerIsInvalid`() {
        assertThat(validateAnswer(emptyList(), count = 3)).isNull()
    }

    @Test
    fun `RF70_thereAreTwentySeedIdeasAllValid`() {
        val asProposed = SEED_IDEAS.map { ProposedIdea(it.title, it.description, it.technique.name) }

        assertThat(SEED_IDEAS).hasSize(20)
        assertThat(validateAnswer(asProposed, count = 20)).isEqualTo(SEED_IDEAS)
        assertThat(SEED_IDEAS.map { it.technique }.toSet()).containsExactlyInAnyOrderElementsOf(Technique.entries)
    }

    @Test
    fun `RF65_techniqueHasSpanishName`() {
        assertThat(Technique.COIL.spanishName()).isEqualTo("Chorizitos")
        assertThat(Technique.entries.map { it.spanishName() }).doesNotHaveDuplicates()
    }
}
