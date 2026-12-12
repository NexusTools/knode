package com.nexustools.knode.aitooling.providers

/**
 * Base64-encoded image attachment included in a [ChatHistoryItem].
 */
data class ChatImageAttachment(
    val mimeType: String,
    val base64Data: String,
    val label: String? = null
)
