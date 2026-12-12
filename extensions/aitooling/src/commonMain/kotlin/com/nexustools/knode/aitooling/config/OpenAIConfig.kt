package com.nexustools.knode.aitooling.config

/**
 * Configuration for the built-in OpenAI provider.
 */
data class OpenAIConfig(
    val apiKey: String = "",
    val model: String = "gpt-4o",
    val thinkingBudgetTokens: Int? = 2048
)
