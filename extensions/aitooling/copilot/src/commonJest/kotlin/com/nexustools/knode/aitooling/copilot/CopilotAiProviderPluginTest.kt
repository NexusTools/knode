package com.nexustools.knode.aitooling.copilot

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.promise.KNodePromise

private class CopilotTestFetch(
    private val handler: (String, KNodeFetchRequestInit) -> KNodeFetchResponse
) : KNodeFetchModule {
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        KNodePromise.resolve(handler(url, init))
    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private class CopilotTestResponse(
    override val status: Int,
    private val textPayload: String = "",
    override val body: KNodeReadable? = null
) : KNodeFetchResponse {
    override val ok: Boolean get() = status in 200..299
    override val statusText: String get() = if (ok) "OK" else "Error"
    override val url: String get() = "https://api.githubcopilot.com"
    override val redirected: Boolean get() = false
    override val headers: KNodeFetchHeaders = FetchHeaders()
    override var bodyUsed: Boolean = false
    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
    override fun bytes(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.from(textPayload))
    override fun text(): KNodePromise<String> = KNodePromise.resolve(textPayload)
    override fun clone(): KNodeFetchResponse = CopilotTestResponse(status, textPayload, body)
}

@JestSuite("CopilotAiProviderPlugin")
val copilotAiProviderPluginSuite: JestSuiteNode = jestSuite("CopilotAiProviderPluginTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        ModelCatalog.clearRegisteredModels()
    }

    it("supports GitHub OAuth device flow with authorization_pending, slow_down, and enterprise hosts") {
        var pollStep = 0
        val recordedDelays = ArrayList<Long>()
        val fetch = CopilotTestFetch { url, _ ->
            when {
                url == "https://ghe.example.com/login/device/code" ->
                    CopilotTestResponse(
                        200,
                        """{"device_code":"dev-123","user_code":"ABCD-1234","verification_uri":"https://ghe.example.com/login/device","expires_in":900,"interval":2}"""
                    )
                url == "https://ghe.example.com/login/oauth/access_token" -> {
                    pollStep++
                    when (pollStep) {
                        1 -> CopilotTestResponse(200, """{"error":"authorization_pending"}""")
                        2 -> CopilotTestResponse(200, """{"error":"slow_down"}""")
                        else -> CopilotTestResponse(200, """{"access_token":"gho_enterprise_ok","token_type":"bearer","scope":"read:user"}""")
                    }
                }
                else -> CopilotTestResponse(404, """{"error":"unexpected $url"}""")
            }
        }
        var fakeTime = 1_000_000L
        val auth = CopilotDeviceAuthManager(fetchModule = fetch, nowMillisProvider = { fakeTime })
        val code = auth.requestDeviceCode(enterpriseHost = "https://ghe.example.com/")
        expect(code.userCode).toBe("ABCD-1234")
        expect(code.githubHost).toBe("ghe.example.com")

        val oauth = auth.pollForAccessToken(
            deviceCode = code,
            delayFn = { ms ->
                recordedDelays += ms
                fakeTime += ms
            }
        )
        expect(oauth.accessToken).toBe("gho_enterprise_ok")
        expect(recordedDelays).toEqual(listOf(2000L, 2000L, 7000L))

        val deniedAuth = CopilotDeviceAuthManager(
            fetchModule = CopilotTestFetch { _, _ -> CopilotTestResponse(200, """{"error":"access_denied"}""") },
            nowMillisProvider = { 1_000_000L }
        )
        var deniedCode: String? = null
        try {
            deniedAuth.pollForAccessToken(code.copy(githubHost = "github.com"), delayFn = {})
        } catch (err: KNodeException) {
            deniedCode = err.code
        }
        expect(deniedCode).toBe("ERR_COPILOT_ACCESS_DENIED")
    }

    it("caches Copilot session tokens, refreshes proactively, and retries once on 401 with exact VS Code headers") {
        var exchangeCount = 0
        var clockSec = 10_000L
        var chatCalls = 0
        val capturedChatHeaders = ArrayList<Map<String, String>>()

        val fetch = CopilotTestFetch { url, init ->
            when {
                url == "https://api.github.com/copilot_internal/v2/token" -> {
                    exchangeCount++
                    expect(init.headers["Authorization"]).toBe("token gho_user_tok")
                    val tok = "tid=session_$exchangeCount"
                    CopilotTestResponse(
                        200,
                        """{"token":"$tok","expires_at":${clockSec + 1800},"refresh_in":1200,"endpoints":{"api":"https://api.individual.githubcopilot.com"},"sku":"copilot_for_business"}"""
                    )
                }
                url == "https://api.individual.githubcopilot.com/models" -> {
                    CopilotTestResponse(
                        200,
                        """{"data":[{"id":"claude-sonnet-4","name":"Claude Sonnet 4","capabilities":{"limits":{"max_context_window_tokens":200000,"max_output_tokens":16384},"supports":{"vision":true,"tool_calls":true,"adaptive_thinking":true}}}]}"""
                    )
                }
                url == "https://api.individual.githubcopilot.com/chat/completions" -> {
                    chatCalls++
                    capturedChatHeaders += init.headers
                    if (init.headers["Authorization"] == "Bearer tid=session_1") {
                        CopilotTestResponse(401, """{"error":"token expired"}""")
                    } else {
                        CopilotTestResponse(
                            200,
                            """data: {"choices":[{"delta":{"reasoning_content":"Thinking...","content":"Copilot OK","tool_calls":[{"index":0,"id":"tc1","function":{"name":"read_file","arguments":"{}"}}]}}]}""" + "\n" + "data: [DONE]\n"
                        )
                    }
                }
                else -> CopilotTestResponse(404)
            }
        }

        val tokenMgr = CopilotSessionTokenManager(
            fetchModule = fetch,
            nowSecondsProvider = { clockSec }
        )
        val first = tokenMgr.getToken("gho_user_tok")
        val second = tokenMgr.getToken("gho_user_tok")
        expect(first.token).toBe("tid=session_1")
        expect(second.token).toBe("tid=session_1")
        expect(exchangeCount).toBe(1)

        val adapter = CopilotAiServiceAdapter(sharedTokenManager = tokenMgr)
        AiProviderRegistry.register(adapter)
        ModelCatalog.registerModels("copilot", CopilotAiServiceAdapter.DEFAULT_FALLBACK_MODELS)

        val discovered = ModelCatalog.fetchAvailableModels("copilot", apiKey = "gho_user_tok", fetchModule = fetch)
        expect(discovered.any { it.id == "claude-sonnet-4" && it.thinking != null && it.parameters == "vision,tools,thinking" }).toBe(true)

        val events = ArrayList<AiStreamEvent>()
        val client = LmStudioAiClient(
            state = object : AiStreamClientHostContext {
                override fun getClientConfig(): MultiProviderClientConfig = MultiProviderClientConfig(
                    activeProvider = "copilot",
                    extra = mapOf(
                        "copilotGithubToken" to BinaryValue.ofString("gho_user_tok"),
                        "copilotModel" to BinaryValue.ofString("claude-sonnet-4")
                    )
                )
            },
            fetchModule = fetch
        )
        client.streamChatCompletion(
            messages = listOf(
                AiChatMessage(role = "user", content = "Inspect image data:image/png;base64,AAAA"),
                AiChatMessage(role = "tool", content = "done", toolCallId = "tc1")
            ),
            reasoningMode = AiReasoningMode.MEDIUM,
            onEvent = { events += it }
        )

        expect(chatCalls).toBe(2)
        val retryHeaders = capturedChatHeaders.last()
        expect(retryHeaders["Authorization"]).toBe("Bearer tid=session_2")
        expect(retryHeaders["Copilot-Integration-Id"]).toBe("vscode-chat")
        expect(retryHeaders["Editor-Version"]).toBe(CopilotHeaders.DEFAULT_EDITOR_VERSION)
        expect(retryHeaders["Editor-Plugin-Version"]).toBe(CopilotHeaders.DEFAULT_EDITOR_PLUGIN_VERSION)
        expect(retryHeaders["Openai-Intent"]).toBe("conversation-panel")
        expect(retryHeaders["X-GitHub-Api-Version"]).toBe("2025-05-01")
        expect(retryHeaders["X-Initiator"]).toBe("agent")
        expect(retryHeaders["Copilot-Vision-Request"]).toBe("true")
        expect(events.any { it is AiStreamEvent.Delta && it.content == "Copilot OK" && it.reasoningContent == "Thinking..." }).toBe(true)
        expect(events.last() is AiStreamEvent.Done).toBe(true)

        // Proactive refresh after refresh_in elapses
        clockSec += 1250L
        val refreshed = tokenMgr.getToken("gho_user_tok")
        expect(refreshed.token).toBe("tid=session_3")
    }

    it("CopilotAiProviderPlugin.register() integrates with ProviderFactory") {
        CopilotAiProviderPlugin.register()
        CopilotAiProviderPlugin.register()

        expect(AiProviderRegistry.getProvider("copilot")).toBeNotNull()
        val created = ProviderFactory.createProvider(
            AppConfig(
                activeProvider = "copilot",
                extra = mapOf("copilotGithubToken" to BinaryValue.ofString("gho_test"))
            )
        )
        expect(created is CopilotProvider).toBe(true)
    }
}
