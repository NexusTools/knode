package com.nexustools.knode.aitooling.providers

/**
 * Single conversation turn item passed to [BaseAIProvider.prompt] and [BaseAIProvider.promptStream].
 */
data class ChatHistoryItem(
    val type: String,
    val text: String,
    val images: List<ChatImageAttachment> = emptyList()
)
