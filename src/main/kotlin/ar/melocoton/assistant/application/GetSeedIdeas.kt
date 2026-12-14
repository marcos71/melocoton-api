package ar.melocoton.assistant.application

import ar.melocoton.assistant.domain.Idea
import ar.melocoton.assistant.domain.SEED_IDEAS
import org.springframework.stereotype.Service

/** The fixed ideas, for inspiration (RF-70). No repository and no `ai_call` row: they cost nothing. */
@Service
class GetSeedIdeas {

    fun get(): List<Idea> = SEED_IDEAS
}
