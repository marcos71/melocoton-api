package ar.melocoton.assistant.domain

import java.math.BigDecimal
import java.math.RoundingMode

/** Price of the model per million tokens, set by configuration (DI-257). */
data class AiPricing(val inputUsdPerMillion: BigDecimal, val outputUsdPerMillion: BigDecimal) {

    /** Rounded to the scale of `ai_call.cost_usd`. */
    fun cost(inputTokens: Int, outputTokens: Int): BigDecimal =
        (inputUsdPerMillion * inputTokens.toBigDecimal() + outputUsdPerMillion * outputTokens.toBigDecimal())
            .divide(TOKENS_PER_PRICE_UNIT, COST_SCALE, RoundingMode.HALF_UP)

    private companion object {
        val TOKENS_PER_PRICE_UNIT: BigDecimal = BigDecimal(1_000_000)
        const val COST_SCALE = 6
    }
}
