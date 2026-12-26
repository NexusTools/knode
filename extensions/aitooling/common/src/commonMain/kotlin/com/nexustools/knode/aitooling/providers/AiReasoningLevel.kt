package com.nexustools.knode.aitooling.providers

/**
 * Varied reasoning effort levels exposed in AI chat controls and settings.
 */
enum class AiReasoningLevel(val wireValue: String) {
    LOW("low"),
    MEDIUM("medium"),
    MAX("max");

    companion object {
        fun fromWireValue(value: String?): AiReasoningLevel? =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) }
    }
}
