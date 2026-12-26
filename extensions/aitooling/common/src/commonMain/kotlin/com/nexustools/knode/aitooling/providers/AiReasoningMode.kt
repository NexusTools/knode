package com.nexustools.knode.aitooling.providers

/**
 * Effective reasoning mode for an AI request, including `"none"` (fast non-reasoning mode).
 */
enum class AiReasoningMode(val wireValue: String) {
    NONE("none"),
    LOW("low"),
    MEDIUM("medium"),
    MAX("max");

    companion object {
        fun fromWireValue(value: String?): AiReasoningMode {
            val cleaned = value?.trim()?.lowercase().orEmpty()
            return when (cleaned) {
                "", "none" -> NONE
                "low" -> LOW
                "max", "high" -> MAX
                else -> MEDIUM
            }
        }

        fun fromLevel(level: AiReasoningLevel): AiReasoningMode = when (level) {
            AiReasoningLevel.LOW -> LOW
            AiReasoningLevel.MEDIUM -> MEDIUM
            AiReasoningLevel.MAX -> MAX
        }
    }
}
