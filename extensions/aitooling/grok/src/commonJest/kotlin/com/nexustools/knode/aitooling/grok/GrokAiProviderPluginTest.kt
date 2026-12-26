package com.nexustools.knode.aitooling.grok

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.GrokConfig
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.GrokProvider
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.ProviderFactory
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

private class GrokTestFetch(
    private val handler: (String, KNodeFetchRequestInit) -> KNodeFetchResponse
) : KNodeFetchModule {
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        KNodePromise.resolve(handler(url, init))
    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private class GrokTestResponse(
    override val status: Int,
    private val textPayload: String = "",
    override val body: KNodeReadable? = null
) : KNodeFetchResponse {
    override val ok: Boolean get() = status in 200..299
    override val statusText: String get() = if (ok) "OK" else "Error"
    override val url: String get() = "https://api.x.ai"
    override val redirected: Boolean get() = false
    override val headers: KNodeFetchHeaders = FetchHeaders()
    override var bodyUsed: Boolean = false
    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
    override fun bytes(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.from(textPayload))
    override fun text(): KNodePromise<String> = KNodePromise.resolve(textPayload)
    override fun clone(): KNodeFetchResponse = GrokTestResponse(status, textPayload, body)
}

@JestSuite("GrokAiProviderPlugin")
val grokAiProviderPluginSuite: JestSuiteNode = jestSuite("GrokAiProviderPluginTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        ModelCatalog.clearRegisteredModels()
    }

    it("GrokAiProviderPlugin.register() registers grok, discovers models, and streams completions") {
        GrokAiProviderPlugin.register()
        GrokAiProviderPlugin.register()

        expect(AiProviderRegistry.getProvider("grok")).toBeNotNull()
        expect(ProviderFactory.createProvider(AppConfig(activeProvider = "grok", grok = GrokConfig("xai-k"))) is GrokProvider).toBe(true)

        var missingErr: KNodeException? = null
        try {
            GrokProvider("")
        } catch (err: KNodeException) {
            missingErr = err
        }
        expect(missingErr?.code).toBe("ERR_MISSING_API_KEY")

        val fetch = GrokTestFetch { url, init ->
            expect(init.headers["Authorization"]).toBe("Bearer xai-k")
            when {
                url.endsWith("/models") -> GrokTestResponse(200, """{"data":[{"id":"grok-4-turbo"}]}""")
                (init.body as? KNodeBuffer)?.toString()?.contains("\"stream\":true") == true ->
                    GrokTestResponse(
                        200,
                        """data: {"choices":[{"delta":{"content":"Grok SSE"}}]}""" + "\n" + "data: [DONE]\n"
                    )
                else -> GrokTestResponse(200, """{"choices":[{"message":{"content":"Grok Sync"}}],"usage":{"prompt_tokens":3,"completion_tokens":2}}""")
            }
        }

        val models = ModelCatalog.fetchAvailableModels("grok", apiKey = "xai-k", fetchModule = fetch)
        expect(models.any { it.id == "grok-4-turbo" }).toBe(true)

        val grok = GrokProvider("xai-k", "grok-4.7", fetchModule = fetch)
        expect(grok.prompt(emptyList(), "hi").text).toBe("Grok Sync")

        val client = LmStudioAiClient(
            state = object : AiStreamClientHostContext {
                override fun getClientConfig(): MultiProviderClientConfig =
                    MultiProviderClientConfig(activeProvider = "grok", grokApiKey = "xai-k", grokModel = "grok-4.7")
            },
            fetchModule = fetch
        )
        val events = mutableListOf<AiStreamEvent>()
        client.streamChatCompletion(listOf(AiChatMessage("user", "hi")), AiReasoningMode.MEDIUM, onEvent = { events.add(it) })
        expect(events.any { it is AiStreamEvent.Delta && it.content == "Grok SSE" }).toBe(true)
        expect(events.last()).toBe(AiStreamEvent.Done)
    }
}
