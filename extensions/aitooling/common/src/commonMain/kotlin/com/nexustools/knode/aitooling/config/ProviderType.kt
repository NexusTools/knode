package com.nexustools.knode.aitooling.config

/**
 * First-party AI provider identifiers matching `@nexustools/aitooling` wire IDs.
 */
enum class ProviderType(val wireId: String) {
    OPENAI("openai"),
    CLAUDE("claude"),
    GEMINI("gemini"),
    GROK("grok"),
    CUSTOM_OPENAI("custom-openai"),
    CUSTOM_CLAUDE("custom-claude"),
    LM_STUDIO("lmstudio"),
    ANTIGRAVITY("antigravity"),
    ANTIGRAVITY_CLI("antigravity-cli"),
    ANTIGRAVITY_PYTHON("antigravity-python"),
    COPILOT("copilot"),
    NONE("");

    companion object {
        fun fromWireId(wireId: String?): ProviderType? {
            val normalized = wireId?.trim().orEmpty()
            return entries.firstOrNull { it.wireId == normalized }
        }
    }
}
