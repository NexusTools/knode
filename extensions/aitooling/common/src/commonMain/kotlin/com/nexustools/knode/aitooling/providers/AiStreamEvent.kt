package com.nexustools.knode.aitooling.providers

/**
 * Unified streaming event normalized across OpenAI, Claude, Gemini, Grok, LM Studio, and custom providers.
 */
sealed interface AiStreamEvent {
    data class Delta(
        val content: String? = null,
        val reasoningContent: String? = null,
        val toolCalls: List<AiToolCallDelta> = emptyList()
    ) : AiStreamEvent

    data object Done : AiStreamEvent

    data class Error(val message: String) : AiStreamEvent
}
