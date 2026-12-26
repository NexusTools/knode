package com.nexustools.knode.aitooling.copilot

/**
 * GitHub OAuth Device Flow verification payload returned by `/login/device/code`.
 */
data class CopilotDeviceCodeResponse(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int,
    val githubHost: String
)
