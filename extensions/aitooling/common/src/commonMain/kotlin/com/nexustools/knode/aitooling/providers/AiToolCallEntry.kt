package com.nexustools.knode.aitooling.providers

/**
 * OpenAI-shaped tool call invocation attached to an assistant [AiChatMessage].
 */
data class AiToolCallEntry(
    val id: String,
    val type: String = "function",
    val function: AiToolCallFunction
)
