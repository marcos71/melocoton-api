package ar.melocoton.assistant.domain

/** The closed list of hand-building techniques an idea can use (DI-257). */
enum class Technique { PINCH, MOLD, COIL, SLAB, BLOCK }

private val SPANISH_TECHNIQUES = mapOf(
    Technique.PINCH to "Pellizco",
    Technique.MOLD to "Molde",
    Technique.COIL to "Chorizitos",
    Technique.SLAB to "Plancha",
    Technique.BLOCK to "Bloque",
)

/** Technique name for the texts people read (DI-20). */
fun Technique.spanishName(): String = SPANISH_TECHNIQUES.getValue(this)
