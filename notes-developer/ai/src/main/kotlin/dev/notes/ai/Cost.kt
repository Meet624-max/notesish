package dev.notes.ai

import kotlin.math.ceil

/** Prices are supplied by the user from their provider's price list; nothing is hard-coded here. */
data class Pricing(val inputPerMillionTokens: Double, val outputPerMillionTokens: Double, val currency: String = "USD")

class CostEstimate(
    val approxInputTokens: Int,
    val maxOutputTokens: Int,
    /** Upper bound if the full output allowance is used; null when the user has not entered prices. */
    val maxCost: Double?,
    val currency: String?,
)

object CostEstimator {
    /**
     * Deliberately pessimistic (3 characters per token). Devanagari and other non-Latin scripts
     * tokenise heavily, so a Latin-text ratio would under-report.
     */
    fun estimateTokens(chars: Int): Int = ceil(chars / 3.0).toInt()

    fun estimate(prompt: BuiltPrompt, maxOutputTokens: Int, pricing: Pricing?): CostEstimate {
        val input = estimateTokens(prompt.system.length + prompt.user.length)
        val cost = pricing?.let { input * it.inputPerMillionTokens / 1_000_000.0 + maxOutputTokens * it.outputPerMillionTokens / 1_000_000.0 }
        return CostEstimate(input, maxOutputTokens, cost, pricing?.currency)
    }

    fun describe(e: CostEstimate): String {
        val base = "About ${e.approxInputTokens} input tokens, up to ${e.maxOutputTokens} output tokens."
        return if (e.maxCost == null) "$base Enter your provider's prices in Settings to see a cost estimate."
        else "$base At most about ${"%.4f".format(e.maxCost)} ${e.currency}, billed by your provider."
    }
}
