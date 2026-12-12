package com.nexustools.knode.aitooling.catalog

/**
 * Metadata, token limits, pricing, and reasoning support for a model in [ModelCatalog].
 */
data class ModelInfo(
    val id: String,
    val name: String,
    val contextWindow: Int,
    val maxOutputTokens: Int? = null,
    val inputCostPer1M: Double = 0.0,
    val outputCostPer1M: Double = 0.0,
    val cachedInputCostPer1M: Double? = null,
    val thinking: ModelThinkingConfig? = null,
    val description: String? = null,
    val parameters: String? = null
)
