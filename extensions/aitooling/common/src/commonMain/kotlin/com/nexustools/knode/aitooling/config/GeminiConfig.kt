package com.nexustools.knode.aitooling.config

/**
 * Configuration for Google Gemini (API key authentication).
 */
data class GeminiConfig(
    val apiKey: String = "",
    val model: String = "gemini-2.5-flash"
)
