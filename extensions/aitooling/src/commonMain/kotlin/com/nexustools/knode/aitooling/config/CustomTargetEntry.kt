package com.nexustools.knode.aitooling.config

/**
 * Custom OpenAI-compatible, Anthropic-compatible, or LM Studio endpoint configuration entry.
 */
data class CustomTargetEntry(
    val id: String = "",
    val label: String = "",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val contextWindow: Int? = null,
    val inputCostPer1M: Double? = null,
    val outputCostPer1M: Double? = null
)
