package ar.melocoton.assistant.domain

/** What the student asks for, already validated (CU-IA1 2a to 2c): optional free text and how many ideas. Blank text means none. */
class IdeaQuery private constructor(val text: String?, val count: Int) {

    companion object {
        const val TEXT_MAX_LENGTH = 300

        /** @throws InvalidQuery the text is longer than [TEXT_MAX_LENGTH] or the count is not between 1 and [AssistantLimits.MAX_IDEA_COUNT] */
        fun of(text: String?, count: Int?): IdeaQuery {
            val trimmedText = text?.trim()?.takeIf { it.isNotEmpty() }
            if (trimmedText != null && trimmedText.length > TEXT_MAX_LENGTH) {
                throw InvalidQuery("La consulta puede tener hasta $TEXT_MAX_LENGTH caracteres.")
            }
            val ideaCount = count ?: AssistantLimits.DEFAULT_IDEA_COUNT
            if (ideaCount !in 1..AssistantLimits.MAX_IDEA_COUNT) {
                throw InvalidQuery("Podés pedir entre 1 y ${AssistantLimits.MAX_IDEA_COUNT} ideas.")
            }
            return IdeaQuery(trimmedText, ideaCount)
        }
    }
}
