package com.nexustools.knode.aitooling.config

/**
 * Per-million-token pricing rates in USD for a model.
 */
data class ModelPricing(
    val inputCostPer1M: Double = 0.0,
    val outputCostPer1M: Double = 0.0
)
