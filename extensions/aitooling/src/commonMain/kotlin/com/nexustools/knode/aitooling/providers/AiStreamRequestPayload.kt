package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.aitooling.tools.OpenAiToolSchema

/**
 * Normalized streaming chat-completion request payload built by [AbstractAiStreamClient].
 */
data class AiStreamRequestPayload(
    val provider: String? = null,
    val model: String,
    val messages: List<AiChatMessage>,
    val tools: List<OpenAiToolSchema> = emptyList(),
    val toolChoice: String = "auto",
    val stream: Boolean = true,
    val temperature: Double = 0.3,
    val reasoningEffort: String = "none",
    val reasoningLevel: AiReasoningLevel? = null,
    val maxReasoningTokens: Int? = null
)
