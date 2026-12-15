package ar.melocoton.assistant.domain

/** A validated piece idea (RF-65). */
data class Idea(val title: String, val description: String, val technique: Technique) {
    companion object {
        const val TITLE_MAX_LENGTH = 80
        const val DESCRIPTION_MAX_LENGTH = 300
    }
}

/** An idea as the model wrote it: nothing is trusted until [validateAnswer] accepts it (RNF-24). */
data class ProposedIdea(val title: String?, val description: String?, val technique: String?)

/**
 * The ideas of a model answer, or null when the answer is not usable. One invalid idea fails the whole answer
 * (02, 7.2), and so does an empty one. Extra ideas beyond [count] are dropped.
 */
fun validateAnswer(proposed: List<ProposedIdea>, count: Int): List<Idea>? {
    if (proposed.isEmpty()) return null
    val ideas = proposed.take(count).map { it.toIdeaOrNull() ?: return null }
    return ideas.takeIf { it.isNotEmpty() }
}

private fun ProposedIdea.toIdeaOrNull(): Idea? {
    val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() && it.length <= Idea.TITLE_MAX_LENGTH } ?: return null
    val cleanDescription = description?.trim()?.takeIf { it.isNotEmpty() && it.length <= Idea.DESCRIPTION_MAX_LENGTH } ?: return null
    val knownTechnique = Technique.entries.firstOrNull { it.name == technique?.trim() } ?: return null
    return Idea(cleanTitle, cleanDescription, knownTechnique)
}
