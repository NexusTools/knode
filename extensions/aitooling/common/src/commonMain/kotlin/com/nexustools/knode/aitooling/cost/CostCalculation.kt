package com.nexustools.knode.aitooling.cost

/**
 * Computed token consumption and USD cost breakdown for an AI completion call.
 */
data class CostCalculation(
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val inputCostUSD: Double,
    val outputCostUSD: Double,
    val totalCostUSD: Double
)
