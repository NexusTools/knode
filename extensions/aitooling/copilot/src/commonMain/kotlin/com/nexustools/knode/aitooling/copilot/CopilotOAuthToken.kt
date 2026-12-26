package com.nexustools.knode.aitooling.copilot

/**
 * Authorized GitHub OAuth access token obtained via GitHub Device Flow for Copilot exchange.
 */
data class CopilotOAuthToken(
    val accessToken: String,
    val tokenType: String = "bearer",
    val scope: String = "",
    val githubHost: String = "github.com"
)
