package com.nexustools.knode.aitooling.config

/**
 * Configuration for the built-in Anthropic Claude provider.
 */
data class ClaudeConfig(
    val apiKey: String = "",
    val model: String = "claude-3-5-sonnet-20241022",
    val thinkingBudgetTokens: Int? = 2048
)
