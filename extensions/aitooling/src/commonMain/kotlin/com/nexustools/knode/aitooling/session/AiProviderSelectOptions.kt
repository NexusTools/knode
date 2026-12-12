package com.nexustools.knode.aitooling.session

import com.nexustools.knode.aitooling.providers.AiProviderRegistry

/**
 * Enumerates built-in and custom registered AI providers for settings dropdowns and schema resolvers.
 */
object AiProviderSelectOptions {
    fun list(): List<AiProviderSelectOption> {
        val builtIn = mutableListOf(
            AiProviderSelectOption(
                label = "🏠 LM Studio (Local Server — default http://localhost:1234)",
                value = "lmstudio"
            ),
            AiProviderSelectOption(
                label = "🟢 OpenAI (GPT-6, GPT-4o, o3-mini, o1)",
                value = "openai"
            ),
            AiProviderSelectOption(
                label = "🟠 Anthropic Claude (Claude Opus 4.8, Sonnet 5, 3.7 Sonnet)",
                value = "claude"
            ),
            AiProviderSelectOption(
                label = "🔵 Google Gemini (API Key — Gemini 3.8 / 2.5 Pro & Flash)",
                value = "gemini"
            ),
            AiProviderSelectOption(
                label = "🌐 Google Gemini (Google One OAuth Subscription)",
                value = "gemini-googleone"
            ),
            AiProviderSelectOption(
                label = "⚫ xAI Grok (Grok 4.7, Grok-2)",
                value = "grok"
            ),
            AiProviderSelectOption(
                label = "🔌 Custom OpenAI-Compatible Endpoint (Ollama / vLLM / OpenRouter)",
                value = "custom-openai"
            ),
            AiProviderSelectOption(
                label = "🔌 Custom Anthropic Claude Endpoint",
                value = "custom-claude"
            )
        )
        for (custom in AiProviderRegistry.getAllProviders()) {
            builtIn.add(
                AiProviderSelectOption(
                    label = "🧩 ${custom.displayName} (${custom.providerId})",
                    value = custom.providerId
                )
            )
        }
        return builtIn
    }
}
