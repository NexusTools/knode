package com.nexustools.knode.aitooling.copilot

/**
 * Short-lived Copilot session token and resolved API endpoint exchanged from
 * `/copilot_internal/v2/token`.
 */
data class CopilotSessionToken(
    val token: String,
    val expiresAtEpochSeconds: Long,
    val refreshInSeconds: Long,
    val apiEndpoint: String = DEFAULT_API_ENDPOINT,
    val sku: String = "",
    val chatEnabled: Boolean = true,
    val fetchedAtEpochSeconds: Long = 0L
) {
    fun needsRefresh(nowEpochSeconds: Long, proactiveSkewSeconds: Long = 60L): Boolean {
        if (nowEpochSeconds + proactiveSkewSeconds >= expiresAtEpochSeconds) return true
        if (refreshInSeconds > 0L && fetchedAtEpochSeconds > 0L) {
            return nowEpochSeconds >= fetchedAtEpochSeconds + refreshInSeconds
        }
        return false
    }

    companion object {
        const val DEFAULT_API_ENDPOINT: String = "https://api.githubcopilot.com"
    }
}
