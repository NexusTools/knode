package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.auth.GoogleOAuthManager
import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.defaultModelDatabase
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.ClaudeConfig
import com.nexustools.knode.aitooling.config.CustomProviderSelection
import com.nexustools.knode.aitooling.config.CustomTargetEntry
import com.nexustools.knode.aitooling.config.GeminiConfig
import com.nexustools.knode.aitooling.config.GeminiOAuthTokens
import com.nexustools.knode.aitooling.config.GrokConfig
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.config.OpenAIConfig
import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.cost.defaultPricingTable
import com.nexustools.knode.aitooling.engine.EngineQueue
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.providers.AnthropicWire
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.ClaudeProvider
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.CustomClaudeProvider
import com.nexustools.knode.aitooling.providers.CustomOpenAIProvider
import com.nexustools.knode.aitooling.providers.GeminiProvider
import com.nexustools.knode.aitooling.providers.GeminiWire
import com.nexustools.knode.aitooling.providers.GrokProvider
import com.nexustools.knode.aitooling.providers.LMStudioProvider
import com.nexustools.knode.aitooling.providers.OpenAIProvider
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse
import com.nexustools.knode.aitooling.providers.resolveReasoningConfig
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

@JestSuite("CostCatalogAndProviders")
val costCatalogAndProvidersSuite: JestSuiteNode = jestSuite("CostCatalogAndProvidersTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        GeminiProvider.clearQuotaResetTimes()
    }

    it("resolveReasoningConfig normalizes all reasoning modes into provider parameters") {
        val none = resolveReasoningConfig(AiReasoningMode.NONE)
        expect(none.mode).toBe(AiReasoningMode.NONE)
        expect(none.maxReasoningTokens).toBe(0)
        expect(none.openaiEffort).toBeNull()
        expect(none.claudeThinkingType).toBeNull()

        val low = resolveReasoningConfig("low")
        expect(low.mode).toBe(AiReasoningMode.LOW)
        expect(low.openaiEffort).toBe("low")
        expect(low.claudeBudgetTokens).toBe(1024)
        expect(low.geminiThinkingLevel).toBe("low")

        val max = resolveReasoningConfig("high")
        expect(max.mode).toBe(AiReasoningMode.MAX)
        expect(max.openaiEffort).toBe("high")
        expect(max.claudeBudgetTokens).toBe(4096)
        expect(max.geminiThinkingLevel).toBe("high")

        val adaptive = resolveReasoningConfig("adaptive")
        expect(adaptive.mode).toBe(AiReasoningMode.MEDIUM)
        expect(adaptive.claudeThinkingType).toBe("adaptive")
        expect(adaptive.maxReasoningTokens).toBe(2048)
    }

    it("CostCalculator computes costs from defaultPricingTable and customPricing overrides") {
        expect(defaultPricingTable.containsKey("gpt-4o")).toBe(true)
        expect(defaultPricingTable.containsKey("claude-sonnet-5")).toBe(true)
        expect(defaultPricingTable.containsKey("gemini-2.5-flash")).toBe(true)
        expect(defaultPricingTable.containsKey("grok-4.7")).toBe(true)

        val calc = CostCalculator.calculateCost("gpt-4o:high", inputTokens = 1_000_000, outputTokens = 500_000)
        expect(calc.inputCostUSD).toBe(2.50)
        expect(calc.outputCostUSD).toBe(5.00)
        expect(calc.totalCostUSD).toBe(7.50)

        val overridden = CostCalculator.calculateCost(
            model = "gpt-4o",
            inputTokens = 500_000,
            outputTokens = 0,
            customPricing = mapOf("gpt-4o" to ModelPricing(inputCostPer1M = 4.0, outputCostPer1M = 8.0))
        )
        expect(overridden.totalCostUSD).toBe(2.0)

        val unknown = CostCalculator.calculateCost("unknown-model", 1000, 1000)
        expect(unknown.totalCostUSD).toBe(0.0)

        val ctxText = CostCalculator.formatCostPromptContext("gpt-4o", 1000, 2000, 0.0225)
        expect(ctxText.contains("[SYSTEM COST CONTEXT]")).toBe(true)
        expect(ctxText.contains("\$2.50/1M input tokens")).toBe(true)
        expect(ctxText.contains("\$0.022500")).toBe(true)
    }

    it("ModelCatalog returns verbatim database entries and fetches REST /models across providers with fallback") {
        expect(defaultModelDatabase.keys.contains("openai")).toBe(true)
        expect(defaultModelDatabase.keys.contains("gemini-googleone")).toBe(true)
        expect(ModelCatalog.getFallbackModels("unknown").first().id).toBe("default-model")

        val openAiFetch = ScriptedFetchModule { url, init ->
            expect(url).toBe("https://api.openai.com/v1/models")
            expect(init.headers["Authorization"]).toBe("Bearer sk-1")
            ScriptedFetchResponse(
                status = 200,
                textPayload = """{"data":[{"id":"gpt-4.1"},{"id":"whisper-1"}]}"""
            )
        }
        val openAiModels = ModelCatalog.fetchAvailableModels("openai", apiKey = "sk-1", fetchModule = openAiFetch)
        expect(openAiModels.any { it.id == "gpt-4.1" }).toBe(true)
        expect(openAiModels.any { it.id == "whisper-1" }).toBe(false)

        val geminiFetch = ScriptedFetchModule { url, _ ->
            expect(url.contains("key=gem-key")).toBe(true)
            ScriptedFetchResponse(
                status = 200,
                textPayload = """{"models":[{"name":"models/gemini-3.9-pro","displayName":"Gemini 3.9 Pro","supportedGenerationMethods":["generateContent"]}]}"""
            )
        }
        val geminiModels = ModelCatalog.fetchAvailableModels("gemini", apiKey = "gem-key", fetchModule = geminiFetch)
        expect(geminiModels.any { it.id == "gemini-3.9-pro" }).toBe(true)

        val failingFetch = ScriptedFetchModule { _, _ ->
            ScriptedFetchResponse(status = 500, textPayload = "boom")
        }
        val fallbackOnError = ModelCatalog.fetchAvailableModels("openai", apiKey = "sk-1", fetchModule = failingFetch)
        expect(fallbackOnError).toEqual(ModelCatalog.getFallbackModels("openai"))
    }

    it("ProviderFactory creates built-in and custom providers and EngineQueue serializes calls") {
        val baseCfg = AppConfig(
            activeProvider = "openai",
            openai = OpenAIConfig(apiKey = "sk", model = "gpt-4o"),
            claude = ClaudeConfig(apiKey = "ak", model = "claude-sonnet-5"),
            gemini = GeminiConfig(apiKey = "gk", model = "gemini-2.5-flash"),
            grok = GrokConfig(apiKey = "xk", model = "grok-2"),
            customOpenAI = CustomProviderSelection(activeTargetId = "o1"),
            customOpenAITargets = listOf(CustomTargetEntry(id = "o1", baseUrl = "http://localhost:8000/v1", apiKey = "k", model = "m1")),
            customClaude = CustomProviderSelection(activeTargetId = "c1"),
            customClaudeTargets = listOf(CustomTargetEntry(id = "c1", baseUrl = "http://localhost:8080", apiKey = "k2", model = "mc1")),
            lmStudioTarget = CustomTargetEntry(baseUrl = "http://localhost:1234", model = "qwen")
        )

        expect(ProviderFactory.createProvider(baseCfg) is OpenAIProvider).toBe(true)
        expect(ProviderFactory.createProvider(baseCfg.copy(activeProvider = "claude")) is ClaudeProvider).toBe(true)
        expect(ProviderFactory.createProvider(baseCfg.copy(activeProvider = "gemini")) is GeminiProvider).toBe(true)
        expect(ProviderFactory.createProvider(baseCfg.copy(activeProvider = "gemini-googleone")) is GeminiProvider).toBe(true)
        expect(ProviderFactory.createProvider(baseCfg.copy(activeProvider = "grok")) is GrokProvider).toBe(true)
        expect(ProviderFactory.createProvider(baseCfg.copy(activeProvider = "lmstudio")) is LMStudioProvider).toBe(true)
        expect(ProviderFactory.createProvider(baseCfg.copy(activeProvider = "custom-openai")) is CustomOpenAIProvider).toBe(true)
        expect(ProviderFactory.createProvider(baseCfg.copy(activeProvider = "custom-claude")) is CustomClaudeProvider).toBe(true)

        var unsupportedErr: KNodeException? = null
        try {
            ProviderFactory.createProvider(baseCfg.copy(activeProvider = "nonexistent"))
        } catch (err: KNodeException) {
            unsupportedErr = err
        }
        expect(unsupportedErr?.code).toBe("ERR_UNSUPPORTED_PROVIDER")

        val customProvider = object : BaseAIProvider() {
            override val providerId: String = "mock-custom"
            override val model: String = "mock-v1"
            override suspend fun prompt(
                history: List<ChatHistoryItem>,
                userPrompt: String,
                options: ProviderPromptOptions?
            ): ProviderResponse {
                recordUsage(100, 50)
                return ProviderResponse("custom:$userPrompt", 100, 50, 0.0)
            }
            override suspend fun promptStream(
                history: List<ChatHistoryItem>,
                userPrompt: String,
                onToken: (String) -> Unit,
                options: ProviderPromptOptions?
            ): ProviderResponse {
                onToken("custom:$userPrompt")
                return ProviderResponse("custom:$userPrompt", 100, 50, 0.0)
            }
        }
        ProviderFactory.registerCustomProvider(object : CustomAiServiceAdapter {
            override val providerId: String = "mock-custom"
            override val displayName: String = "Mock Custom"
            override val fallbackModels: List<ModelInfo> = listOf(ModelInfo("mock-v1", "Mock V1", 4096))
            override fun createProvider(config: AppConfig, oauthManager: GoogleOAuthManager?): BaseAIProvider = customProvider
        })

        expect(ProviderFactory.createProvider(baseCfg.copy(activeProvider = "mock-custom"))).toBe(customProvider)
        expect(ModelCatalog.getFallbackModels("mock-custom").map { it.id }).toEqual(listOf("mock-v1"))

        val events = mutableListOf<String>()
        val slowProvider = object : BaseAIProvider() {
            override val providerId: String = "slow"
            override val model: String = "slow-1"
            override suspend fun prompt(
                history: List<ChatHistoryItem>,
                userPrompt: String,
                options: ProviderPromptOptions?
            ): ProviderResponse {
                events.add("start:$userPrompt")
                delay(20)
                events.add("end:$userPrompt")
                return ProviderResponse("ok:$userPrompt", 1, 1, 0.0)
            }
            override suspend fun promptStream(
                history: List<ChatHistoryItem>,
                userPrompt: String,
                onToken: (String) -> Unit,
                options: ProviderPromptOptions?
            ): ProviderResponse = prompt(history, userPrompt, options)
        }
        val queue = EngineQueue(slowProvider)
        val results = coroutineScope {
            listOf(
                async { queue.prompt(emptyList(), "A") },
                async { queue.prompt(emptyList(), "B") }
            ).awaitAll()
        }
        expect(results).toEqual(listOf("ok:A", "ok:B"))
        expect(events).toEqual(listOf("start:A", "end:A", "start:B", "end:B"))
    }

    it("GeminiProvider backs off Google One OAuth quota errors and falls back to API key") {
        val fetch = ScriptedFetchModule { url, init ->
            if (init.headers["Authorization"]?.startsWith("Bearer ") == true) {
                ScriptedFetchResponse(status = 429, textPayload = "RESOURCE_EXHAUSTED quota")
            } else {
                expect(url.contains("key=api-fallback")).toBe(true)
                ScriptedFetchResponse(
                    status = 200,
                    textPayload = """{"candidates":[{"content":{"parts":[{"text":"fallback ok"}]}}],"usageMetadata":{"promptTokenCount":10,"candidatesTokenCount":5}}"""
                )
            }
        }
        val oauthMgr = GoogleOAuthManager("cid", "csec", fetchModule = fetch)
        val provider = GeminiProvider(
            config = GeminiConfig(
                apiKey = "api-fallback",
                model = "gemini-2.5-flash",
                oauthTokens = GeminiOAuthTokens(
                    accessToken = "tok",
                    expiryDate = 9_999_999_999_999L
                )
            ),
            oauthManager = oauthMgr,
            isGoogleOne = false,
            fetchModule = fetch
        )

        val res = provider.prompt(emptyList(), "Hello")
        expect(res.text).toBe("fallback ok")
        expect(GeminiProvider.getQuotaResetTime("gemini-2.5-flash") > 0L).toBe(true)
        expect(fetch.requests.size).toBe(2)

        // Second request skips OAuth while quota window is active
        val res2 = provider.prompt(emptyList(), "Hello again")
        expect(res2.text).toBe("fallback ok")
        expect(fetch.requests.size).toBe(3)
    }

    it("fails fast on blank API key for default cloud endpoints, omits auth headers on unauthenticated local endpoints, and rejects malformed tool-call JSON") {
        fun assertMissingApiKey(block: () -> Unit) {
            var caught: KNodeException? = null
            try {
                block()
            } catch (err: KNodeException) {
                caught = err
            }
            expect(caught?.code).toBe("ERR_MISSING_API_KEY")
        }

        assertMissingApiKey { ClaudeProvider("") }
        assertMissingApiKey { OpenAIProvider("   ") }
        assertMissingApiKey { GrokProvider("") }

        val localHeadersFetch = ScriptedFetchModule { url, _ ->
            if (url.endsWith("/v1/messages")) {
                ScriptedFetchResponse(200, textPayload = """{"content":[{"type":"text","text":"local-claude"}],"usage":{"input_tokens":1,"output_tokens":1}}""")
            } else {
                ScriptedFetchResponse(200, textPayload = """{"choices":[{"message":{"content":"local-openai"}}],"usage":{"prompt_tokens":1,"completion_tokens":1}}""")
            }
        }
        val localOpenAi = OpenAIProvider("", baseUrl = "http://localhost:8000/v1", fetchModule = localHeadersFetch)
        val localClaude = ClaudeProvider("", baseUrl = "http://localhost:8080", fetchModule = localHeadersFetch)
        val customOpenAi = CustomOpenAIProvider("http://localhost:8000/v1", "", "local-m", fetchModule = localHeadersFetch)
        val customClaude = CustomClaudeProvider("http://localhost:8080", "", "local-c", fetchModule = localHeadersFetch)

        expect(localOpenAi.prompt(emptyList(), "hi").text).toBe("local-openai")
        expect(localClaude.prompt(emptyList(), "hi").text).toBe("local-claude")
        expect(customOpenAi.prompt(emptyList(), "hi").text).toBe("local-openai")
        expect(customClaude.prompt(emptyList(), "hi").text).toBe("local-claude")
        for (req in localHeadersFetch.requests) {
            expect(req.second.headers.containsKey("Authorization")).toBe(false)
            expect(req.second.headers.containsKey("x-api-key")).toBe(false)
        }

        val badToolPayload = AiStreamRequestPayload(
            model = "claude-sonnet-5",
            messages = listOf(
                AiChatMessage(
                    role = "assistant",
                    content = null,
                    toolCalls = listOf(
                        AiToolCallEntry(
                            id = "tc1",
                            function = AiToolCallFunction(name = "lookup", arguments = "{bad-json")
                        )
                    )
                )
            )
        )
        var anthropicToolErr: KNodeException? = null
        try {
            AnthropicWire.buildStreamRequestJson(badToolPayload)
        } catch (err: KNodeException) {
            anthropicToolErr = err
        }
        expect(anthropicToolErr?.code).toBe("ERR_INVALID_TOOL_ARGS")

        var geminiToolErr: KNodeException? = null
        try {
            GeminiWire.buildStreamRequestJson(badToolPayload)
        } catch (err: KNodeException) {
            geminiToolErr = err
        }
        expect(geminiToolErr?.code).toBe("ERR_INVALID_TOOL_ARGS")

        val cancellingFetch = ScriptedFetchModule { _, _ ->
            throw CancellationException("aborted")
        }
        var cancelledPropagated = false
        try {
            ModelCatalog.fetchAvailableModels("openai", apiKey = "sk-1", fetchModule = cancellingFetch)
        } catch (_: CancellationException) {
            cancelledPropagated = true
        }
        expect(cancelledPropagated).toBe(true)
    }
}
