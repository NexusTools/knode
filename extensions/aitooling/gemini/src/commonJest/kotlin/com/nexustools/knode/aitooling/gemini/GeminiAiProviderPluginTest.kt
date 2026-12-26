package com.nexustools.knode.aitooling.gemini

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.GeminiConfig
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.providers.GeminiProvider
import com.nexustools.knode.aitooling.providers.GeminiWire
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

private class GeminiTestFetch(
    private val handler: (String, KNodeFetchRequestInit) -> KNodeFetchResponse
) : KNodeFetchModule {
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        KNodePromise.resolve(handler(url, init))
    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private class GeminiTestResponse(
    override val status: Int,
    private val textPayload: String = "",
    override val body: KNodeReadable? = null
) : KNodeFetchResponse {
    override val ok: Boolean get() = status in 200..299
    override val statusText: String get() = if (ok) "OK" else "Error"
    override val url: String get() = "https://generativelanguage.googleapis.com"
    override val redirected: Boolean get() = false
    override val headers: KNodeFetchHeaders = FetchHeaders()
    override var bodyUsed: Boolean = false
    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
    override fun bytes(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.from(textPayload))
    override fun text(): KNodePromise<String> = KNodePromise.resolve(textPayload)
    override fun clone(): KNodeFetchResponse = GeminiTestResponse(status, textPayload, body)
}

@JestSuite("GeminiAiProviderPlugin")
val geminiAiProviderPluginSuite: JestSuiteNode = jestSuite("GeminiAiProviderPluginTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        ModelCatalog.clearRegisteredModels()
    }

    it("GeminiAiProviderPlugin.register() registers API-key gemini provider and discovers models") {
        GeminiAiProviderPlugin.register()
        GeminiAiProviderPlugin.register()

        expect(AiProviderRegistry.getProvider("gemini")).toBeNotNull()
        expect(ProviderFactory.createProvider(AppConfig(activeProvider = "gemini", gemini = GeminiConfig("gem-k"))) is GeminiProvider).toBe(true)

        val fetch = GeminiTestFetch { url, _ ->
            expect(url).toContain("key=gem-k")
            GeminiTestResponse(200, """{"models":[{"name":"models/gemini-3.9-pro","displayName":"Gemini 3.9 Pro","supportedGenerationMethods":["generateContent"]}]}""")
        }
        val models = ModelCatalog.fetchAvailableModels("gemini", apiKey = "gem-k", fetchModule = fetch)
        expect(models.any { it.id == "gemini-3.9-pro" }).toBe(true)
    }

    it("GeminiProvider, GeminiWire, and LmStudioAiClient stream SSE, validate blank key, and reject malformed tool JSON") {
        GeminiAiProviderPlugin.register()

        var missingErr: KNodeException? = null
        try {
            GeminiProvider(GeminiConfig(apiKey = "")).prompt(emptyList(), "hi")
        } catch (err: KNodeException) {
            missingErr = err
        }
        expect(missingErr?.code).toBe("ERR_MISSING_API_KEY")

        val badToolPayload = AiStreamRequestPayload(
            model = "gemini-2.5-flash",
            messages = listOf(
                AiChatMessage(
                    role = "assistant",
                    content = null,
                    toolCalls = listOf(AiToolCallEntry("tc1", function = AiToolCallFunction("paint", "{bad")))
                )
            )
        )
        var badToolErr: KNodeException? = null
        try {
            GeminiWire.buildStreamRequestJson(badToolPayload)
        } catch (err: KNodeException) {
            badToolErr = err
        }
        expect(badToolErr?.code).toBe("ERR_INVALID_TOOL_ARGS")

        val fetch = GeminiTestFetch { url, _ ->
            expect(url).toContain("key=gem-k")
            if (url.contains("streamGenerateContent")) {
                GeminiTestResponse(
                    200,
                    """data: {"candidates":[{"content":{"parts":[{"text":"Think","thought":true},{"text":"Reply"},{"functionCall":{"name":"paint","args":{"color":"blue"}}}]}}],"usageMetadata":{"promptTokenCount":5,"candidatesTokenCount":3}}""" + "\n"
                )
            } else {
                GeminiTestResponse(200, """{"candidates":[{"content":{"parts":[{"text":"Sync Gem"}]}}],"usageMetadata":{"promptTokenCount":2,"candidatesTokenCount":1}}""")
            }
        }

        val gem = GeminiProvider(GeminiConfig("gem-k", "gemini-2.5-flash:low"), fetchModule = fetch)
        expect(gem.prompt(emptyList(), "hi").text).toBe("Sync Gem")
        val reasons = mutableListOf<String>()
        expect(gem.promptStream(emptyList(), "hi", onToken = {}, options = ProviderPromptOptions(onReasoningToken = { reasons.add(it) })).text).toBe("Reply")
        expect(reasons).toEqual(listOf("Think"))

        val client = LmStudioAiClient(
            state = object : AiStreamClientHostContext {
                override fun getClientConfig(): MultiProviderClientConfig =
                    MultiProviderClientConfig(activeProvider = "gemini", geminiApiKey = "gem-k", geminiModel = "gemini-2.5-flash")
            },
            fetchModule = fetch
        )
        val events = mutableListOf<AiStreamEvent>()
        client.streamChatCompletion(listOf(AiChatMessage("user", "Paint")), AiReasoningMode.NONE, onEvent = { events.add(it) })
        expect(events.any { it is AiStreamEvent.Delta && it.toolCalls.firstOrNull()?.function?.name == "paint" }).toBe(true)
        expect(events.last()).toBe(AiStreamEvent.Done)
    }
}
