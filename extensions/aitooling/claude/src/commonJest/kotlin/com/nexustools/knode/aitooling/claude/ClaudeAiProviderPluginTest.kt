package com.nexustools.knode.aitooling.claude

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.ClaudeConfig
import com.nexustools.knode.aitooling.config.CustomProviderSelection
import com.nexustools.knode.aitooling.config.CustomTargetEntry
import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.providers.AnthropicWire
import com.nexustools.knode.aitooling.providers.ClaudeProvider
import com.nexustools.knode.aitooling.providers.CustomClaudeProvider
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.promise.KNodePromise

private class ClaudeTestFetch(
    private val handler: (String, KNodeFetchRequestInit) -> KNodeFetchResponse
) : KNodeFetchModule {
    val requests = mutableListOf<Pair<String, KNodeFetchRequestInit>>()
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        requests.add(url to init)
        return KNodePromise.resolve(handler(url, init))
    }
    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private class ClaudeTestResponse(
    override val status: Int,
    private val textPayload: String = "",
    override val body: KNodeReadable? = null
) : KNodeFetchResponse {
    override val ok: Boolean get() = status in 200..299
    override val statusText: String get() = if (ok) "OK" else "Error"
    override val url: String get() = "https://api.anthropic.com"
    override val redirected: Boolean get() = false
    override val headers: KNodeFetchHeaders = FetchHeaders()
    override var bodyUsed: Boolean = false
    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
    override fun bytes(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.from(textPayload))
    override fun text(): KNodePromise<String> = KNodePromise.resolve(textPayload)
    override fun clone(): KNodeFetchResponse = ClaudeTestResponse(status, textPayload, body)
}

@JestSuite("ClaudeAiProviderPlugin")
val claudeAiProviderPluginSuite: JestSuiteNode = jestSuite("ClaudeAiProviderPluginTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        ModelCatalog.clearRegisteredModels()
    }

    it("ClaudeAiProviderPlugin.register() registers claude & custom-claude and discovers models") {
        ClaudeAiProviderPlugin.register()
        ClaudeAiProviderPlugin.register()

        expect(AiProviderRegistry.getProvider("claude")).toBeNotNull()
        expect(AiProviderRegistry.getProvider("custom-claude")).toBeNotNull()

        val cfg = AppConfig(
            activeProvider = "claude",
            claude = ClaudeConfig("sk-ant-test", "claude-sonnet-5"),
            customClaude = CustomProviderSelection("c1"),
            customClaudeTargets = listOf(CustomTargetEntry("c1", "Local Claude", "http://127.0.0.1:8080", "", "local-c"))
        )
        expect(ProviderFactory.createProvider(cfg) is ClaudeProvider).toBe(true)
        expect(ProviderFactory.createProvider(cfg.copy(activeProvider = "custom-claude")) is CustomClaudeProvider).toBe(true)

        val fetch = ClaudeTestFetch { url, init ->
            expect(url).toBe("https://api.anthropic.com/v1/models")
            expect(init.headers["x-api-key"]).toBe("sk-ant-test")
            ClaudeTestResponse(200, """{"data":[{"id":"claude-5-test","display_name":"Claude 5"}]}""")
        }
        val models = ModelCatalog.fetchAvailableModels("claude", apiKey = "sk-ant-test", fetchModule = fetch)
        expect(models.any { it.id == "claude-5-test" }).toBe(true)
    }

    it("ClaudeProvider, CustomClaudeProvider, AnthropicWire, and LmStudioAiClient normalize SSE & validate errors") {
        ClaudeAiProviderPlugin.register()

        var missingErr: KNodeException? = null
        try {
            ClaudeProvider("")
        } catch (err: KNodeException) {
            missingErr = err
        }
        expect(missingErr?.code).toBe("ERR_MISSING_API_KEY")

        val badToolPayload = AiStreamRequestPayload(
            model = "claude-sonnet-5",
            messages = listOf(
                AiChatMessage(
                    role = "assistant",
                    content = null,
                    toolCalls = listOf(AiToolCallEntry("tc1", function = AiToolCallFunction("lookup", "{bad")))
                )
            )
        )
        var badToolErr: KNodeException? = null
        try {
            AnthropicWire.buildStreamRequestJson(badToolPayload)
        } catch (err: KNodeException) {
            badToolErr = err
        }
        expect(badToolErr?.code).toBe("ERR_INVALID_TOOL_ARGS")

        val fetch = ClaudeTestFetch { url, init ->
            expect(url).toBe("https://api.anthropic.com/v1/messages")
            expect(init.headers["anthropic-version"]).toBe("2023-06-01")
            if (PlatformAiTooling.isBrowserEnvironment()) {
                expect(init.headers["anthropic-dangerous-direct-browser-access"]).toBe("true")
            }
            val body = (init.body as? KNodeBuffer)?.toString().orEmpty()
            if (body.contains("\"stream\":true")) {
                ClaudeTestResponse(
                    200,
                    listOf(
                        """data: {"type":"message_start","message":{"usage":{"input_tokens":5}}}""",
                        """data: {"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"Plan."}}""",
                        """data: {"type":"content_block_start","content_block":{"type":"tool_use","id":"tu_1","name":"lookup"}}""",
                        """data: {"type":"content_block_delta","delta":{"type":"input_json_delta","partial_json":"{\"q\":\"x\"}"}}""",
                        """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Done."}}""",
                        """data: {"type":"message_delta","usage":{"output_tokens":3}}"""
                    ).joinToString("\n")
                )
            } else {
                ClaudeTestResponse(200, """{"content":[{"type":"text","text":"Claude Sync"}],"usage":{"input_tokens":2,"output_tokens":1}}""")
            }
        }

        val claude = ClaudeProvider("ant-k", "claude-sonnet-5:high", fetchModule = fetch)
        expect(claude.prompt(emptyList(), "hi").text).toBe("Claude Sync")
        val thinkList = mutableListOf<String>()
        expect(
            claude.promptStream(emptyList(), "hi", onToken = {}, options = ProviderPromptOptions(onReasoningToken = { thinkList.add(it) })).text
        ).toBe("Done.")
        expect(thinkList).toEqual(listOf("Plan."))

        val client = LmStudioAiClient(
            state = object : AiStreamClientHostContext {
                override fun getClientConfig(): MultiProviderClientConfig =
                    MultiProviderClientConfig(activeProvider = "claude", claudeApiKey = "ant-k", claudeModel = "claude-sonnet-5")
            },
            fetchModule = fetch
        )
        val events = mutableListOf<AiStreamEvent>()
        client.streamChatCompletion(listOf(AiChatMessage("user", "Hi")), AiReasoningMode.LOW, onEvent = { events.add(it) })
        expect(events.any { it is AiStreamEvent.Delta && it.toolCalls.firstOrNull()?.function?.name == "lookup" }).toBe(true)
        expect(events.last()).toBe(AiStreamEvent.Done)
    }
}
