package ar.melocoton.assistant.domain

/** A piece as the provider sees it. [status] is the Spanish name. */
data class PromptPiece(val name: String, val notes: String?, val status: String)

/**
 * What is sent to the provider (RF-66): the student's pieces and the query. The type has no field for the
 * student's id, name, email or phone, so personal data cannot travel by construction.
 */
class IdeaPrompt private constructor(val pieces: List<PromptPiece>, val query: String?, val count: Int) {

    companion object {
        /** How many pieces the use case asks for (DI-256); [MAX_PIECES] is the hard cap of RN-22. */
        const val PROMPT_PIECES = 15
        const val MAX_PIECES = 20
        const val NAME_MAX_LENGTH = 100
        const val NOTES_MAX_LENGTH = 200

        fun of(pieces: List<PromptPiece>, query: IdeaQuery): IdeaPrompt = IdeaPrompt(
            pieces = pieces.take(MAX_PIECES).map {
                it.copy(name = it.name.take(NAME_MAX_LENGTH), notes = it.notes?.take(NOTES_MAX_LENGTH))
            },
            query = query.text,
            count = query.count,
        )
    }
}
