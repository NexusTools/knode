package com.nexustools.knode.aitooling.providers

/**
 * Provider-normalized reasoning configuration resolved from an [AiReasoningMode] or string suffix.
 */
data class ResolvedReasoningConfig(
    val mode: AiReasoningMode,
    val openaiEffort: String? = null,
    val claudeThinkingType: String? = null,
    val claudeBudgetTokens: Int? = null,
    val geminiThinkingLevel: String? = null,
    val geminiThinkingBudget: Int? = null,
    val maxReasoningTokens: Int? = null
)

/**
 * Normalizes optional reasoning modes (`"none"`, `"low"`, `"medium"`, `"max"`, `"high"`, `"adaptive"`)
 * into provider-specific parameters for OpenAI, Claude, Gemini, Grok, and LM Studio.
 */
fun resolveReasoningConfig(rawMode: String? = null): ResolvedReasoningConfig {
    val cleaned = rawMode?.trim()?.lowercase().orEmpty()
    return when {
        cleaned.isEmpty() || cleaned == "none" -> ResolvedReasoningConfig(
            mode = AiReasoningMode.NONE,
            maxReasoningTokens = 0
        )
        cleaned == "adaptive" -> ResolvedReasoningConfig(
            mode = AiReasoningMode.MEDIUM,
            openaiEffort = "medium",
            claudeThinkingType = "adaptive",
            geminiThinkingLevel = "medium",
            geminiThinkingBudget = 2048,
            maxReasoningTokens = 2048
        )
        cleaned == "low" -> ResolvedReasoningConfig(
            mode = AiReasoningMode.LOW,
            openaiEffort = "low",
            claudeThinkingType = "enabled",
            claudeBudgetTokens = 1024,
            geminiThinkingLevel = "low",
            geminiThinkingBudget = 1024,
            maxReasoningTokens = 1024
        )
        cleaned == "max" || cleaned == "high" -> ResolvedReasoningConfig(
            mode = AiReasoningMode.MAX,
            openaiEffort = "high",
            claudeThinkingType = "enabled",
            claudeBudgetTokens = 4096,
            geminiThinkingLevel = "high",
            geminiThinkingBudget = 4096,
            maxReasoningTokens = 4096
        )
        else -> ResolvedReasoningConfig(
            mode = AiReasoningMode.MEDIUM,
            openaiEffort = "medium",
            claudeThinkingType = "enabled",
            claudeBudgetTokens = 2048,
            geminiThinkingLevel = "medium",
            geminiThinkingBudget = 2048,
            maxReasoningTokens = 2048
        )
    }
}

/**
 * Normalizes an [AiReasoningMode] into provider-specific parameters.
 */
fun resolveReasoningConfig(mode: AiReasoningMode?): ResolvedReasoningConfig =
    resolveReasoningConfig(mode?.wireValue)
