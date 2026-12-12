package com.nexustools.knode.aitooling.providers

/**
 * Completion result returned by [BaseAIProvider.prompt] and [BaseAIProvider.promptStream].
 */
data class ProviderResponse(
    val text: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val costUSD: Double
)
