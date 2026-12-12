package com.nexustools.knode.aitooling.config

/**
 * Configuration for Google Gemini (API key and/or Google One OAuth tokens).
 */
data class GeminiConfig(
    val apiKey: String = "",
    val model: String = "gemini-2.5-flash",
    val oauthTokens: GeminiOAuthTokens? = null
)
