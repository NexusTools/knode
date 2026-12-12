package com.nexustools.knode.aitooling.config

/**
 * Google OAuth credentials persisted for Gemini / Google One AI Code API access.
 */
data class GeminiOAuthTokens(
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val expiryDate: Long? = null
)
