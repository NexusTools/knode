package com.nexustools.knode.aitooling.copilot

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Exchanges GitHub OAuth tokens for short-lived Copilot session tokens via
 * `GET https://<githubApiHost>/copilot_internal/v2/token`, caching per account/host with
 * [KNodePlatformLock], proactive refresh, and explicit 401 invalidation.
 */
class CopilotSessionTokenManager(
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch(),
    private val editorVersion: String = CopilotHeaders.DEFAULT_EDITOR_VERSION,
    private val editorPluginVersion: String = CopilotHeaders.DEFAULT_EDITOR_PLUGIN_VERSION,
    private val proactiveSkewSeconds: Long = 60L,
    private val nowSecondsProvider: () -> Long = { KNodeModuleAccess.nowMillis() / 1000L }
) {
    private val lock = KNodePlatformLock()
    private val cache = LinkedHashMap<String, CopilotSessionToken>()

    fun resolveGithubApiHost(enterpriseHost: String? = null): String {
        val raw = enterpriseHost?.trim()?.takeIf { it.isNotEmpty() } ?: return DEFAULT_GITHUB_API_HOST
        val host = raw.removePrefix("https://").removePrefix("http://").trimEnd('/')
        if (host.equals("github.com", ignoreCase = true) || host.equals(DEFAULT_GITHUB_API_HOST, ignoreCase = true)) {
            return DEFAULT_GITHUB_API_HOST
        }
        return if (host.startsWith("api.")) host else "api.$host"
    }

    private fun cacheKey(githubOAuthToken: String, apiHost: String): String =
        "$apiHost|${githubOAuthToken.trim()}"

    suspend fun getToken(
        githubOAuthToken: String,
        enterpriseHost: String? = null,
        forceRefresh: Boolean = false,
        signal: KNodeAbortSignal? = null
    ): CopilotSessionToken {
        val trimmedToken = githubOAuthToken.trim()
        if (trimmedToken.isEmpty()) {
            throw KNodeException(
                "GitHub OAuth token is required to obtain a Copilot session token",
                code = "ERR_MISSING_API_KEY"
            )
        }
        val apiHost = resolveGithubApiHost(enterpriseHost)
        val key = cacheKey(trimmedToken, apiHost)
        val now = nowSecondsProvider()

        if (!forceRefresh) {
            val cached = lock.withLock { cache[key] }
            if (cached != null && !cached.needsRefresh(now, proactiveSkewSeconds)) {
                return cached
            }
        }

        val fresh = exchangeToken(trimmedToken, apiHost, now, signal)
        lock.withLock {
            cache[key] = fresh
        }
        return fresh
    }

    fun invalidate(githubOAuthToken: String, enterpriseHost: String? = null) {
        val key = cacheKey(githubOAuthToken, resolveGithubApiHost(enterpriseHost))
        lock.withLock {
            cache.remove(key)
        }
    }

    fun clearCache() {
        lock.withLock {
            cache.clear()
        }
    }

    private suspend fun exchangeToken(
        githubOAuthToken: String,
        apiHost: String,
        nowSeconds: Long,
        signal: KNodeAbortSignal?
    ): CopilotSessionToken {
        val url = "https://$apiHost/copilot_internal/v2/token"
        val pluginAgent = editorPluginVersion.substringAfter('/', editorPluginVersion)
        val res = fetchModule.fetch(
            url,
            KNodeFetchRequestInit(
                method = "GET",
                headers = mapOf(
                    "Authorization" to "token $githubOAuthToken",
                    "Accept" to "application/json",
                    "Editor-Version" to editorVersion,
                    "Editor-Plugin-Version" to editorPluginVersion,
                    "User-Agent" to "GithubCopilot/$pluginAgent"
                ),
                signal = signal
            )
        ).await()
        val body = res.text().await()
        if (!res.ok) {
            throw KNodeException(
                "Copilot token exchange failed (HTTP ${res.status}): $body",
                code = "ERR_COPILOT_TOKEN_EXCHANGE_${res.status}"
            )
        }
        val data = BinaryObjectCodec.jsonToValue(body)
        val sessionToken = data["token"]?.asString().orEmpty()
        if (sessionToken.isBlank()) {
            throw KNodeException(
                "Copilot token exchange returned empty token",
                code = "ERR_COPILOT_TOKEN_EMPTY"
            )
        }
        val expiresAt = data["expires_at"]?.asLong() ?: (nowSeconds + 1800L)
        val refreshIn = data["refresh_in"]?.asLong() ?: 1500L
        val apiEndpoint = data["endpoints"]?.get("api")?.asString()
            ?.trim()
            ?.trimEnd('/')
            ?.takeIf { it.isNotEmpty() }
            ?: CopilotSessionToken.DEFAULT_API_ENDPOINT
        val sku = data["sku"]?.asString().orEmpty()
        val chatEnabled = data["chat_enabled"]?.asBoolean() ?: true
        return CopilotSessionToken(
            token = sessionToken,
            expiresAtEpochSeconds = expiresAt,
            refreshInSeconds = refreshIn,
            apiEndpoint = apiEndpoint,
            sku = sku,
            chatEnabled = chatEnabled,
            fetchedAtEpochSeconds = nowSeconds
        )
    }

    companion object {
        const val DEFAULT_GITHUB_API_HOST: String = "api.github.com"
    }
}
