package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.auth.GoogleOAuthManager
import com.nexustools.knode.aitooling.config.GeminiOAuthTokens
import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.fetch.KNodeFetch
import com.nexustools.knode.modules.http.KNodeHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

@JestSuite("GoogleOAuthManager")
val googleOAuthManagerSuite: JestSuiteNode = jestSuite("GoogleOAuthManagerTest") {

    it("requires non-blank clientId and clientSecret and generates PKCE S256 auth URLs") {
        ensureAiToolingTestPlatformInstalled()

        var blankIdErr: KNodeException? = null
        try {
            GoogleOAuthManager(clientId = "", clientSecret = "secret")
        } catch (err: KNodeException) {
            blankIdErr = err
        }
        expect(blankIdErr?.code).toBe("ERR_INVALID_ARG_VALUE")

        var blankSecretErr: KNodeException? = null
        try {
            GoogleOAuthManager(clientId = "client", clientSecret = "   ")
        } catch (err: KNodeException) {
            blankSecretErr = err
        }
        expect(blankSecretErr?.code).toBe("ERR_INVALID_ARG_VALUE")

        val mgr = GoogleOAuthManager(clientId = "my-client", clientSecret = "my-secret", redirectPort = 3456)
        val url = mgr.generateAuthUrl()
        expect(url.contains("client_id=my-client")).toBe(true)
        expect(url.contains("code_challenge_method=S256")).toBe(true)
        expect(url.contains("code_challenge=")).toBe(true)
        expect(url.contains("redirect_uri=http%3A%2F%2F127.0.0.1%3A3456%2Foauth2callback")).toBe(true)
    }

    it("throws KNodeUnsupportedCapabilityException on browser targets and exchanges loopback code against local token endpoint on non-browser targets", timeoutMs = 20_000L) {
        ensureAiToolingTestPlatformInstalled()

        if (PlatformAiTooling.isBrowserEnvironment()) {
            val browserMgr = GoogleOAuthManager("cid", "csec")
            var unsupported: KNodeUnsupportedCapabilityException? = null
            try {
                browserMgr.startOAuthFlow()
            } catch (err: KNodeUnsupportedCapabilityException) {
                unsupported = err
            }
            expect(unsupported).toBeNotNull()
            return@it
        }

        val (tokens, refreshed) = runOnDefaultLoop {
            // 1. Start local mock OAuth token endpoint
            val tokenServer = KNodeHttp.createServer { req, res ->
                val body = StringBuilder()
                req.onData { buf -> body.append(buf.toString()) }
                req.onEnd {
                    val reqBody = body.toString()
                    val payload = if ("grant_type=refresh_token" in reqBody) {
                        """{"access_token":"refreshed-tok","expires_in":3600}"""
                    } else {
                        expect("code=auth-code-123" in reqBody).toBe(true)
                        expect("code_verifier=" in reqBody).toBe(true)
                        """{"access_token":"initial-tok","refresh_token":"ref-tok-1","expires_in":3600}"""
                    }
                    val bytes = payload.encodeToByteArray()
                    res.writeHead(
                        200,
                        headers = mapOf(
                            "Content-Type" to "application/json",
                            "Content-Length" to bytes.size.toString()
                        )
                    )
                    res.end(KNodeBuffer.wrap(bytes))
                }
            }

            try {
                val tokenPortDeferred = CompletableDeferred<Int>()
                tokenServer.listen(0, "127.0.0.1") {
                    tokenPortDeferred.complete(tokenServer.address()!!.port)
                }
                val tokenPort = tokenPortDeferred.await()

                val mgr = GoogleOAuthManager(
                    clientId = "test-cid",
                    clientSecret = "test-csec",
                    redirectPort = 0,
                    tokenUrl = "http://127.0.0.1:$tokenPort/token"
                )

                val authUrlReady = CompletableDeferred<String>()
                val flowResult = coroutineScope {
                    val flowJob = async {
                        mgr.startOAuthFlow { url ->
                            authUrlReady.complete(url)
                        }
                    }
                    val generatedUrl = authUrlReady.await()
                    val redirectParam = generatedUrl.substringAfter("redirect_uri=").substringBefore("&")
                        .replace("%3A", ":").replace("%2F", "/")
                    val callbackResp = KNodeFetch.fetch(
                        "$redirectParam?code=auth-code-123",
                        KNodeFetchRequestInit(method = "GET")
                    ).await()
                    expect(callbackResp.status).toBe(200)
                    flowJob.await()
                }

                // Fresh token is returned directly
                expect(mgr.getValidAccessToken(flowResult)).toBe("initial-tok")

                // Expired token triggers refresh POST to local token server
                val expired = GeminiOAuthTokens(
                    accessToken = "old-tok",
                    refreshToken = "ref-tok-1",
                    expiryDate = 1L
                )
                val refreshedTok = mgr.getValidAccessToken(expired)
                flowResult to refreshedTok
            } finally {
                tokenServer.close().await()
            }
        }

        expect(tokens.accessToken).toBe("initial-tok")
        expect(tokens.refreshToken).toBe("ref-tok-1")
        expect(refreshed).toBe("refreshed-tok")
    }

    it("HTML-escapes error parameters in OAuth callback responses", timeoutMs = 20_000L) {
        ensureAiToolingTestPlatformInstalled()
        if (PlatformAiTooling.isBrowserEnvironment()) {
            return@it
        }

        val (status, htmlBody, errCode) = runOnDefaultLoop {
            val mgr = GoogleOAuthManager("test-cid", "test-csec", redirectPort = 0)
            val authUrlReady = CompletableDeferred<String>()
            coroutineScope {
                val flowJob = async {
                    try {
                        mgr.startOAuthFlow { url -> authUrlReady.complete(url) }
                        null
                    } catch (err: KNodeException) {
                        err.code
                    }
                }
                val generatedUrl = authUrlReady.await()
                val redirectParam = generatedUrl.substringAfter("redirect_uri=").substringBefore("&")
                    .replace("%3A", ":").replace("%2F", "/")
                val resp = KNodeFetch.fetch(
                    "$redirectParam?error=%3Cscript%3Ealert(1)%3C%2Fscript%3E",
                    KNodeFetchRequestInit(method = "GET")
                ).await()
                val text = resp.text().await()
                Triple(resp.status, text, flowJob.await())
            }
        }

        expect(status).toBe(400)
        expect(htmlBody.contains("<script>")).toBe(false)
        expect(htmlBody.contains("&lt;script&gt;alert(1)&lt;/script&gt;")).toBe(true)
        expect(errCode).toBe("ERR_OAUTH_FAILED")
    }
}
