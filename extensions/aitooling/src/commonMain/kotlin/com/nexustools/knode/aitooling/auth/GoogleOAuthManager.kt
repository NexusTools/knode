package com.nexustools.knode.aitooling.auth

import com.nexustools.knode.aitooling.config.GeminiOAuthTokens
import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.api.KNodeCryptoModule
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeHttpModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.url.URL
import com.nexustools.knode.modules.url.URLSearchParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * Manages Google OAuth 2.0 PKCE authorization, loopback callback handling, and token refresh
 * for Gemini / Google One API access.
 *
 * Both [clientId] and [clientSecret] are required and must be supplied by the host application.
 */
class GoogleOAuthManager(
    private val clientId: String,
    private val clientSecret: String,
    private val redirectPort: Int = DEFAULT_REDIRECT_PORT,
    private val webStartUrl: String? = null,
    private val tokenUrl: String = DEFAULT_TOKEN_URL,
    private val authUrl: String = DEFAULT_AUTH_URL,
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch(),
    private val httpModule: KNodeHttpModule = KNodeModuleAccess.http(),
    private val cryptoModule: KNodeCryptoModule = KNodeModuleAccess.crypto()
) {
    init {
        if (clientId.isBlank() || clientSecret.isBlank()) {
            throw KNodeException(
                message = "GoogleOAuthManager requires both non-blank clientId and clientSecret.",
                code = "ERR_INVALID_ARG_VALUE"
            )
        }
    }

    val redirectUri: String = "http://127.0.0.1:$redirectPort/oauth2callback"

    private var lastCodeVerifier: String? = null

    /**
     * Generates a Google OAuth authorization URL with S256 PKCE parameters.
     */
    fun generateAuthUrl(overrideRedirectUri: String = redirectUri): String {
        val verifier = cryptoModule.randomBytes(32).toString(KNodeBufferEncoding.BASE64URL)
        lastCodeVerifier = verifier
        val challenge = cryptoModule.createHash("sha256")
            .update(verifier, KNodeBufferEncoding.UTF8)
            .digest(KNodeBufferEncoding.BASE64URL)

        val params = URLSearchParams(
            listOf(
                "client_id" to clientId,
                "redirect_uri" to overrideRedirectUri,
                "response_type" to "code",
                "access_type" to "offline",
                "prompt" to "consent",
                "scope" to GEMINI_OAUTH_SCOPES.joinToString(" "),
                "code_challenge" to challenge,
                "code_challenge_method" to "S256"
            )
        )
        val sep = if ('?' in authUrl) "&" else "?"
        return "$authUrl$sep$params"
    }

    /**
     * Starts a loopback HTTP server on `127.0.0.1` listening on `/oauth2callback` and completes
     * once Google redirects back with `access_token`, `code`, or `error`.
     */
    suspend fun startOAuthFlow(onAuthUrlGenerated: ((String) -> Unit)? = null): GeminiOAuthTokens {
        if (PlatformAiTooling.isBrowserEnvironment()) {
            throw KNodeUnsupportedCapabilityException(
                capability = "google-oauth-loopback",
                message = "GoogleOAuthManager loopback OAuth server is not supported on browser targets."
            )
        }

        val scope = CoroutineScope(coroutineContext)
        val result = CompletableDeferred<GeminiOAuthTokens>()
        val server = httpModule.createServer()
        var effectiveRedirectUri = redirectUri
        var boundPort = redirectPort

        server.onError { err ->
            if (!result.isCompleted) {
                result.completeExceptionally(
                    KNodeException(
                        message = "Failed to start OAuth server on port $redirectPort: ${err.message}",
                        cause = err,
                        code = "ERR_OAUTH_SERVER"
                    )
                )
            }
        }

        server.onRequest { req, res ->
            val rawUrl = req.url ?: return@onRequest
            val parsedUrl = try {
                URL(rawUrl, "http://127.0.0.1:$boundPort")
            } catch (err: Throwable) {
                if (!result.isCompleted) {
                    result.completeExceptionally(
                        KNodeException("Invalid OAuth callback URL '$rawUrl': ${err.message}", err, "ERR_OAUTH_CALLBACK")
                    )
                }
                return@onRequest
            }

            if (parsedUrl.pathname != "/oauth2callback") {
                val notFoundBody = KNodeBuffer.from("Not Found")
                res.writeHead(404, headers = mapOf("Content-Type" to "text/plain; charset=utf-8"))
                res.end(notFoundBody)
                return@onRequest
            }

            val query = parsedUrl.searchParams
            val error = query.get("error")
            val accessToken = query.get("access_token")
            val refreshToken = query.get("refresh_token")
            val expiresIn = query.get("expires_in")?.toLongOrNull()
            val code = query.get("code")

            fun respondHtmlAndSettle(status: Int, html: String, settle: () -> Unit) {
                res.writeHead(status, headers = mapOf("Content-Type" to "text/html; charset=utf-8"))
                res.end(KNodeBuffer.from(html))
                    .then { settle() }
                    .catchError { settle() }
            }

            if (!error.isNullOrBlank()) {
                val escapedError = escapeHtml(error)
                respondHtmlAndSettle(400, "<h1>Authentication Failed</h1><p>$escapedError</p>") {
                    result.completeExceptionally(
                        KNodeException("OAuth process failed: $error", code = "ERR_OAUTH_FAILED")
                    )
                }
                return@onRequest
            }

            if (!accessToken.isNullOrBlank()) {
                val tokens = GeminiOAuthTokens(
                    accessToken = accessToken,
                    refreshToken = refreshToken?.takeIf { it.isNotBlank() },
                    expiryDate = expiresIn?.let { KNodeModuleAccess.nowMillis() + it * 1000L }
                )
                respondHtmlAndSettle(
                    200,
                    "<h1>Authentication Successful!</h1><p>You can close this browser window and return to the application.</p>"
                ) {
                    result.complete(tokens)
                }
                return@onRequest
            }

            if (!code.isNullOrBlank()) {
                scope.launch {
                    try {
                        val tokens = exchangeCodeForTokens(code, effectiveRedirectUri)
                        val html = "<h1>Authentication Successful!</h1><p>You can close this browser window and return to the application.</p>"
                        res.writeHead(200, headers = mapOf("Content-Type" to "text/html; charset=utf-8"))
                        res.end(KNodeBuffer.from(html)).await()
                        result.complete(tokens)
                    } catch (err: Throwable) {
                        if (err is CancellationException) throw err
                        val escapedMsg = escapeHtml(err.message ?: "Unknown error")
                        val html = "<h1>Internal Error</h1><p>$escapedMsg</p>"
                        res.writeHead(500, headers = mapOf("Content-Type" to "text/html; charset=utf-8"))
                        try {
                            res.end(KNodeBuffer.from(html)).await()
                        } catch (writeErr: Throwable) {
                            if (writeErr is CancellationException) throw writeErr
                            KNodeModuleAccess.logger.warn("Failed to write OAuth error HTML response:", writeErr.message ?: writeErr.toString())
                        }
                        result.completeExceptionally(err)
                    }
                }
                return@onRequest
            }

            respondHtmlAndSettle(400, "<h1>Authentication Failed</h1><p>Missing OAuth code or access_token.</p>") {
                result.completeExceptionally(
                    KNodeException("OAuth callback missing code and access_token.", code = "ERR_OAUTH_CALLBACK")
                )
            }
        }

        server.listen(redirectPort, "127.0.0.1") {
            boundPort = server.address()?.port ?: redirectPort
            effectiveRedirectUri = "http://127.0.0.1:$boundPort/oauth2callback"
            val generatedUrl = generateAuthUrl(effectiveRedirectUri)
            onAuthUrlGenerated?.invoke(webStartUrl ?: generatedUrl)
        }

        return try {
            result.await()
        } finally {
            try {
                server.close().await()
            } catch (closeErr: Throwable) {
                if (closeErr is CancellationException) throw closeErr
                KNodeModuleAccess.logger.warn("Failed to close OAuth loopback server:", closeErr.message ?: closeErr.toString())
            }
        }
    }

    /**
     * Returns a valid access token from [savedTokens], refreshing it via [tokenUrl] if expired.
     */
    suspend fun getValidAccessToken(savedTokens: GeminiOAuthTokens?): String {
        if (savedTokens == null) {
            throw KNodeException(
                message = "No Google OAuth tokens found. Please sign in with Google in Settings.",
                code = "ERR_NO_OAUTH_TOKENS"
            )
        }

        val expiryDate = savedTokens.expiryDate ?: 0L
        val isExpired = KNodeModuleAccess.nowMillis() >= expiryDate - 60_000L

        if (isExpired && !savedTokens.refreshToken.isNullOrBlank()) {
            val refreshed = refreshAccessToken(savedTokens.refreshToken)
            return refreshed.accessToken.orEmpty()
        }

        return savedTokens.accessToken.orEmpty()
    }

    /**
     * Exchanges an authorization [code] for OAuth tokens using [tokenUrl].
     */
    suspend fun exchangeCodeForTokens(
        code: String,
        effectiveRedirectUri: String = redirectUri
    ): GeminiOAuthTokens {
        val pairs = mutableListOf(
            "code" to code,
            "client_id" to clientId,
            "client_secret" to clientSecret,
            "redirect_uri" to effectiveRedirectUri,
            "grant_type" to "authorization_code"
        )
        lastCodeVerifier?.let { pairs.add("code_verifier" to it) }
        return postTokenRequest(pairs)
    }

    /**
     * Refreshes an expired access token using [refreshToken].
     */
    suspend fun refreshAccessToken(refreshToken: String): GeminiOAuthTokens =
        postTokenRequest(
            listOf(
                "client_id" to clientId,
                "client_secret" to clientSecret,
                "refresh_token" to refreshToken,
                "grant_type" to "refresh_token"
            ),
            fallbackRefreshToken = refreshToken
        )

    private suspend fun postTokenRequest(
        formPairs: List<Pair<String, String>>,
        fallbackRefreshToken: String? = null
    ): GeminiOAuthTokens {
        val formBody = URLSearchParams(formPairs).toString()
        val response = fetchModule.fetch(
            tokenUrl,
            KNodeFetchRequestInit(
                method = "POST",
                headers = mapOf(
                    "Content-Type" to "application/x-www-form-urlencoded",
                    "Accept" to "application/json"
                ),
                body = KNodeBuffer.from(formBody)
            )
        ).await()

        val text = response.text().await()
        if (!response.ok) {
            throw KNodeException(
                message = "Google OAuth token request failed (${response.status}): $text",
                code = "ERR_OAUTH_TOKEN_HTTP_${response.status}"
            )
        }

        val parsed = BinaryObjectCodec.jsonToValue(text)
        val err = parsed["error"]?.asString()
        if (!err.isNullOrBlank()) {
            val desc = parsed["error_description"]?.asString() ?: err
            throw KNodeException("Google OAuth token error: $desc", code = "ERR_OAUTH_TOKEN_ERROR")
        }

        val access = parsed["access_token"]?.asString()
            ?: throw KNodeException("Google OAuth token response missing access_token", code = "ERR_OAUTH_TOKEN_RESPONSE")
        val refresh = parsed["refresh_token"]?.asString()?.takeIf { it.isNotBlank() } ?: fallbackRefreshToken
        val expiresIn = parsed["expires_in"]?.let { if (it.isNull) null else it.asLong() }
        val expiryDate = expiresIn?.let { KNodeModuleAccess.nowMillis() + it * 1000L }

        return GeminiOAuthTokens(
            accessToken = access,
            refreshToken = refresh,
            expiryDate = expiryDate
        )
    }

    private fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    companion object {
        const val DEFAULT_REDIRECT_PORT = 3000
        const val DEFAULT_AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
        const val DEFAULT_TOKEN_URL = "https://oauth2.googleapis.com/token"
        val GEMINI_OAUTH_SCOPES: List<String> = listOf(
            "https://www.googleapis.com/auth/cloud-platform",
            "openid",
            "profile",
            "email"
        )
    }
}
