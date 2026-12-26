package com.nexustools.knode.aitooling.providers

/**
 * Optional per-request overrides for [BaseAIProvider.prompt] and [BaseAIProvider.promptStream].
 */
data class ProviderPromptOptions(
    val reasoningMode: AiReasoningMode? = null,
    val onReasoningToken: ((String) -> Unit)? = null
)
