package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.aitooling.providers.AiReasoningMode

/**
 * Ordered thinking/reasoning effort levels supported by the adaptive orchestrator.
 */
enum class OrchestratorThinkingLevel(
    val wireValue: String,
    val rank: Int
) {
    NONE("none", 0),
    LOW("low", 1),
    MEDIUM("medium", 2),
    HIGH("high", 3),
    MAX("max", 4);

    fun toAiReasoningMode(): AiReasoningMode = when (this) {
        NONE -> AiReasoningMode.NONE
        LOW -> AiReasoningMode.LOW
        MEDIUM -> AiReasoningMode.MEDIUM
        HIGH, MAX -> AiReasoningMode.MAX
    }

    companion object {
        fun fromWireValue(raw: String?): OrchestratorThinkingLevel? {
            val cleaned = raw?.trim()?.lowercase().orEmpty()
            return when (cleaned) {
                "none" -> NONE
                "low" -> LOW
                "medium", "adaptive" -> MEDIUM
                "high" -> HIGH
                "max", "xhigh" -> MAX
                else -> null
            }
        }
    }
}
