package com.nexustools.knode.aitooling.config

/**
 * Built-in AI provider identifiers matching `@nexustools/aitooling` wire IDs.
 */
enum class ProviderType(val wireId: String) {
    OPENAI("openai"),
    CLAUDE("claude"),
    GEMINI("gemini"),
    GEMINI_GOOGLE_ONE("gemini-googleone"),
    GROK("grok"),
    CUSTOM_OPENAI("custom-openai"),
    CUSTOM_CLAUDE("custom-claude"),
    LM_STUDIO("lmstudio"),
    NONE("");

    companion object {
        fun fromWireId(wireId: String?): ProviderType? {
            val normalized = wireId?.trim().orEmpty()
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}
