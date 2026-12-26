package com.nexustools.knode.aitooling.providers

/**
 * OpenAI-shaped conversation message used by [AbstractAiStreamClient] and [LmStudioAiClient].
 */
data class AiChatMessage(
    val role: String,
    val content: String? = null,
    val name: String? = null,
    val toolCallId: String? = null,
    val toolCalls: List<AiToolCallEntry>? = null,
    val images: List<ChatImageAttachment> = emptyList()
)
