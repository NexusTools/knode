package com.nexustools.knode.aitooling.providers

/**
 * Accumulated token and cost totals tracked by a [BaseAIProvider] instance.
 */
data class ProviderCostSummary(
    val accumulatedInputTokens: Int,
    val accumulatedOutputTokens: Int,
    val accumulatedCostUSD: Double
)
