package com.nexustools.knode.aitooling.openai

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.CustomProviderSelection
import com.nexustools.knode.aitooling.config.CustomTargetEntry
import com.nexustools.knode.aitooling.config.OpenAIConfig
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.CustomOpenAIProvider
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.OpenAIProvider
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

private class OpenAiTestFetch(
    private val handler: (String, KNodeFetchRequestInit) -> KNodeFetchResponse
) : KNodeFetchModule {
    val requests = mutableListOf<Pair<String, KNodeFetchRequestInit>>()
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> {
        requests.add(url to init)
        return KNodePromise.resolve(handler(url, init))
    }
    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private class OpenAiTestResponse(
    override val status: Int,
    private val textPayload: String = "",
    override val body: KNodeReadable? = null
) : KNodeFetchResponse {
    override val ok: Boolean get() = status in 200..299
    override val statusText: String get() = if (ok) "OK" else "Error"
    override val url: String get() = "https://api.openai.com"
    override val redirected: Boolean get() = false
    override val headers: KNodeFetchHeaders = FetchHeaders()
    override var bodyUsed: Boolean = false
    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
    override fun bytes(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.from(textPayload))
    override fun text(): KNodePromise<String> = KNodePromise.resolve(textPayload)
    override fun clone(): KNodeFetchResponse = OpenAiTestResponse(status, textPayload, body)
}

@JestSuite("OpenAiProviderPlugin")
val openAiProviderPluginSuite: JestSuiteNode = jestSuite("OpenAiProviderPluginTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        ModelCatalog.clearRegisteredModels()
    }

    it("OpenAiProviderPlugin.register() registers openai & custom-openai idempotently and discovers models") {
        OpenAiProviderPlugin.register()
        OpenAiProviderPlugin.register()

        expect(AiProviderRegistry.getProvider("openai")).toBeNotNull()
        expect(AiProviderRegistry.getProvider("custom-openai")).toBeNotNull()
        expect(ModelCatalog.getFallbackModels("openai").any { it.id == "gpt-4o" }).toBe(true)

        val cfg = AppConfig(
            activeProvider = "openai",
            openai = OpenAIConfig("sk-test", "gpt-4o"),
            customOpenAI = CustomProviderSelection("t1"),
            customOpenAITargets = listOf(CustomTargetEntry("t1", "Local", "http://127.0.0.1:8000/v1", "", "local-m"))
        )
        expect(ProviderFactory.createProvider(cfg) is OpenAIProvider).toBe(true)
        expect(ProviderFactory.createProvider(cfg.copy(activeProvider = "custom-openai")) is CustomOpenAIProvider).toBe(true)

        val fetch = OpenAiTestFetch { url, init ->
            if (url.contains("api.openai.com/v1/models")) {
                expect(init.headers["Authorization"]).toBe("Bearer sk-test")
                OpenAiTestResponse(200, """{"data":[{"id":"gpt-4.1"},{"id":"whisper-1"}]}""")
            } else {
                OpenAiTestResponse(200, """{"data":[{"id":"local-llama","context_length":32768}]}""")
            }
        }
        val models = ModelCatalog.fetchAvailableModels("openai", apiKey = "sk-test", fetchModule = fetch)
        expect(models.any { it.id == "gpt-4.1" }).toBe(true)
        expect(models.any { it.id == "whisper-1" }).toBe(false)

        val customModels = ModelCatalog.fetchAvailableModels("custom-openai", baseUrl = "http://127.0.0.1:8000/v1", fetchModule = fetch)
        expect(customModels.single().id).toBe("local-llama")
    }

    it("OpenAIProvider, CustomOpenAIProvider, and LmStudioAiClient execute prompt/stream and validate missing API key") {
        OpenAiProviderPlugin.register()

        var missingKeyErr: KNodeException? = null
        try {
            OpenAIProvider("   ")
        } catch (err: KNodeException) {
            missingKeyErr = err
        }
        expect(missingKeyErr?.code).toBe("ERR_MISSING_API_KEY")

        val fetch = OpenAiTestFetch { _, init ->
            val body = (init.body as? KNodeBuffer)?.toString().orEmpty()
            if (body.contains("\"stream\":true")) {
                OpenAiTestResponse(
                    200,
                    listOf(
                        """data: {"choices":[{"delta":{"reasoning_content":"think","content":"Hi "}}]}""",
                        """data: {"choices":[{"delta":{"content":"OpenAI"}}],"usage":{"prompt_tokens":4,"completion_tokens":2}}""",
                        "data: [DONE]"
                    ).joinToString("\n")
                )
            } else {
                OpenAiTestResponse(200, """{"choices":[{"message":{"content":"Sync OK"}}],"usage":{"prompt_tokens":3,"completion_tokens":2}}""")
            }
        }

        val oai = OpenAIProvider("sk-1", "gpt-4o:low", fetchModule = fetch)
        expect(oai.prompt(listOf(ChatHistoryItem("user", "a")), "b").text).toBe("Sync OK")
        val reasons = mutableListOf<String>()
        expect(
            oai.promptStream(
                emptyList(),
                "b",
                onToken = {},
                options = com.nexustools.knode.aitooling.providers.ProviderPromptOptions(onReasoningToken = { reasons.add(it) })
            ).text
        ).toBe("Hi OpenAI")
        expect(reasons).toEqual(listOf("think"))

        val custom = CustomOpenAIProvider("http://127.0.0.1:8000/v1", "", "local-m", fetchModule = fetch)
        expect(custom.prompt(emptyList(), "hi").text).toBe("Sync OK")
        expect(fetch.requests.last().second.headers.containsKey("Authorization")).toBe(false)

        val client = LmStudioAiClient(
            state = object : AiStreamClientHostContext {
                override fun getClientConfig(): MultiProviderClientConfig =
                    MultiProviderClientConfig(activeProvider = "openai", openaiApiKey = "sk-1", openaiModel = "gpt-4o")
            },
            fetchModule = fetch
        )
        val events = mutableListOf<AiStreamEvent>()
        client.streamChatCompletion(listOf(AiChatMessage("user", "hi")), AiReasoningMode.LOW, onEvent = { events.add(it) })
        expect(events.any { it is AiStreamEvent.Delta && it.content == "OpenAI" }).toBe(true)
        expect(events.last()).toBe(AiStreamEvent.Done)
    }
}
