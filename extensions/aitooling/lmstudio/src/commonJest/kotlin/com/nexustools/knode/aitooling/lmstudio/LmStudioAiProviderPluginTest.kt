package com.nexustools.knode.aitooling.lmstudio

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.CustomTargetEntry
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.LMStudioProvider
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.promise.KNodePromise

private class LmStudioTestFetch(
    private val handler: (String, KNodeFetchRequestInit) -> KNodeFetchResponse
) : KNodeFetchModule {
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        KNodePromise.resolve(handler(url, init))
    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private class LmStudioTestResponse(
    override val status: Int,
    private val textPayload: String = "",
    override val body: KNodeReadable? = null
) : KNodeFetchResponse {
    override val ok: Boolean get() = status in 200..299
    override val statusText: String get() = if (ok) "OK" else "Error"
    override val url: String get() = "http://127.0.0.1:1234/v1"
    override val redirected: Boolean get() = false
    override val headers: KNodeFetchHeaders = FetchHeaders()
    override var bodyUsed: Boolean = false
    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
    override fun bytes(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.from(textPayload))
    override fun text(): KNodePromise<String> = KNodePromise.resolve(textPayload)
    override fun clone(): KNodeFetchResponse = LmStudioTestResponse(status, textPayload, body)
}

@JestSuite("LmStudioAiProviderPlugin")
val lmStudioAiProviderPluginSuite: JestSuiteNode = jestSuite("LmStudioAiProviderPluginTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        ModelCatalog.clearRegisteredModels()
    }

    it("LmStudioAiProviderPlugin.register() registers lmstudio, discovers local models, and streams completions") {
        LmStudioAiProviderPlugin.register()
        LmStudioAiProviderPlugin.register()

        expect(AiProviderRegistry.getProvider("lmstudio")).toBeNotNull()
        val created = ProviderFactory.createProvider(
            AppConfig(
                activeProvider = "lmstudio",
                lmStudioTarget = CustomTargetEntry(baseUrl = "http://127.0.0.1:1234", model = "qwen2.5-coder")
            )
        )
        expect(created is LMStudioProvider).toBe(true)
        expect((created as LMStudioProvider).baseUrl).toBe("http://127.0.0.1:1234/v1")

        val fetch = LmStudioTestFetch { url, init ->
            when {
                url == "http://127.0.0.1:1234/v1/models" ->
                    LmStudioTestResponse(200, """{"data":[{"id":"qwen2.5-coder-32b","context_length":65536}]}""")
                (init.body as? KNodeBuffer)?.toString()?.contains("\"stream\":true") == true ->
                    LmStudioTestResponse(
                        200,
                        """data: {"choices":[{"delta":{"content":"Local SSE"}}]}""" + "\n" + "data: [DONE]\n"
                    )
                else ->
                    LmStudioTestResponse(
                        200,
                        """{"choices":[{"message":{"content":"Local Sync"}}],"usage":{"prompt_tokens":4,"completion_tokens":2}}"""
                    )
            }
        }

        val models = ModelCatalog.fetchAvailableModels("lmstudio", baseUrl = "http://127.0.0.1:1234", fetchModule = fetch)
        expect(models.any { it.id == "qwen2.5-coder-32b" && it.contextWindow == 65536 }).toBe(true)

        val lms = LMStudioProvider("http://127.0.0.1:1234", "qwen2.5-coder-32b", fetchModule = fetch)
        expect(lms.prompt(emptyList(), "hi", ProviderPromptOptions(reasoningMode = AiReasoningMode.MEDIUM)).text).toBe("Local Sync")

        val client = LmStudioAiClient(
            state = object : AiStreamClientHostContext {
                override fun getClientConfig(): MultiProviderClientConfig =
                    MultiProviderClientConfig(
                        activeProvider = "lmstudio",
                        lmStudioUrl = "http://127.0.0.1:1234",
                        aiModel = "qwen2.5-coder-32b"
                    )
            },
            fetchModule = fetch
        )
        val events = ArrayList<AiStreamEvent>()
        client.streamChatCompletion(
            messages = listOf(AiChatMessage(role = "user", content = "hi")),
            reasoningMode = AiReasoningMode.MEDIUM,
            onEvent = { events.add(it) }
        )
        expect(events.any { it is AiStreamEvent.Delta && it.content == "Local SSE" }).toBe(true)
        expect(events.last() is AiStreamEvent.Done).toBe(true)
    }
}
