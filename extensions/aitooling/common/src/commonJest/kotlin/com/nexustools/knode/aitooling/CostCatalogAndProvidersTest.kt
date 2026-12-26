package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.defaultModelDatabase
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.config.ProviderType
import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.cost.defaultPricingTable
import com.nexustools.knode.aitooling.engine.EngineQueue
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.ChatImageAttachment
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.OpenAiWire
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse
import com.nexustools.knode.aitooling.providers.WireJsonSupport
import com.nexustools.knode.aitooling.providers.resolveReasoningConfig
import com.nexustools.knode.api.KNodeFetchModule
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
        ModelCatalog.clearRegisteredModels()
        CostCalculator.clearRegisteredPricing()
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

    it("CostCalculator computes costs from defaultPricingTable, dynamic plugin pricing, and customPricing overrides") {
        expect(defaultPricingTable.containsKey("gpt-4o")).toBe(true)
        expect(defaultPricingTable.containsKey("claude-sonnet-5")).toBe(true)
        expect(defaultPricingTable.containsKey("gemini-2.5-flash")).toBe(true)
        expect(defaultPricingTable.containsKey("grok-4.7")).toBe(true)

        val calc = CostCalculator.calculateCost("gpt-4o:high", inputTokens = 1_000_000, outputTokens = 500_000)
        expect(calc.inputCostUSD).toBe(2.50)
        expect(calc.outputCostUSD).toBe(5.00)
        expect(calc.totalCostUSD).toBe(7.50)

        CostCalculator.registerPricing(mapOf("plugin-model" to ModelPricing(3.0, 6.0)))
        expect(CostCalculator.calculateCost("plugin-model", 1_000_000, 500_000).totalCostUSD).toBe(6.0)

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

    it("ModelCatalog and AiProviderRegistry register/unregister adapters dynamically and propagate cancellation") {
        expect(ProviderType.ANTIGRAVITY.wireId).toBe("antigravity")
        expect(ProviderType.ANTIGRAVITY_CLI.wireId).toBe("antigravity-cli")
        expect(ProviderType.ANTIGRAVITY_PYTHON.wireId).toBe("antigravity-python")
        expect(ProviderType.COPILOT.wireId).toBe("copilot")
        expect(ProviderType.fromWireId("gemini-googleone")).toBeNull()
        expect(ModelCatalog.getFallbackModels("unknown").first().id).toBe("default-model")

        var blankErr: KNodeException? = null
        try {
            AiProviderRegistry.register(object : CustomAiServiceAdapter {
                override val providerId: String = "   "
                override val displayName: String = "Blank"
            })
        } catch (err: KNodeException) {
            blankErr = err
        }
        expect(blankErr?.code).toBe("ERR_INVALID_ARG_VALUE")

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
        AiProviderRegistry.register(object : CustomAiServiceAdapter {
            override val providerId: String = "mock-custom"
            override val displayName: String = "Mock Custom"
            override val fallbackModels: List<ModelInfo> = listOf(ModelInfo("mock-v1", "Mock V1", 4096))
            override fun createProvider(config: AppConfig): BaseAIProvider = customProvider
            override suspend fun fetchModels(
                apiKey: String?,
                baseUrl: String?,
                config: MultiProviderClientConfig?,
                fetchModule: KNodeFetchModule
            ): List<ModelInfo> {
                val res = fetchModule.fetch("https://mock.test/models").await()
                if (!res.ok) throw KNodeException("HTTP ${res.status}", code = "ERR_HTTP_${res.status}")
                return listOf(ModelInfo("mock-live", "Mock Live", 8192))
            }
        })

        expect(defaultModelDatabase.containsKey("mock-custom")).toBe(true)
        expect(ProviderFactory.createProvider(AppConfig(activeProvider = "mock-custom"))).toBe(customProvider)
        expect(ModelCatalog.getFallbackModels("mock-custom").map { it.id }).toEqual(listOf("mock-v1"))

        val okFetch = ScriptedFetchModule { _, _ -> ScriptedFetchResponse(200, textPayload = "{}") }
        expect(ModelCatalog.fetchAvailableModels("mock-custom", fetchModule = okFetch).single().id).toBe("mock-live")

        val failingFetch = ScriptedFetchModule { _, _ -> ScriptedFetchResponse(500, textPayload = "boom") }
        expect(ModelCatalog.fetchAvailableModels("mock-custom", fetchModule = failingFetch).single().id).toBe("mock-v1")

        val cancellingFetch = ScriptedFetchModule { _, _ -> throw CancellationException("aborted") }
        var cancelledPropagated = false
        try {
            ModelCatalog.fetchAvailableModels("mock-custom", fetchModule = cancellingFetch)
        } catch (_: CancellationException) {
            cancelledPropagated = true
        }
        expect(cancelledPropagated).toBe(true)

        var unsupportedErr: KNodeException? = null
        try {
            ProviderFactory.createProvider(AppConfig(activeProvider = "nonexistent"))
        } catch (err: KNodeException) {
            unsupportedErr = err
        }
        expect(unsupportedErr?.code).toBe("ERR_UNSUPPORTED_PROVIDER")

        expect(AiProviderRegistry.unregister("mock-custom")).toBe(true)
        expect(AiProviderRegistry.getProvider("mock-custom")).toBeNull()
    }

    it("EngineQueue serializes concurrent calls and WireJsonSupport/OpenAiWire format payloads and reject bad JSON") {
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

        val historyMsgs = OpenAiWire.buildHistoryMessages(
            listOf(ChatHistoryItem("user", "look", listOf(ChatImageAttachment("image/png", "AAAA")))),
            "next"
        )
        expect(historyMsgs.size).toBe(2)

        val streamReqJson = OpenAiWire.buildStreamRequestJson(
            AiStreamRequestPayload(
                model = "test-model",
                messages = listOf(
                    AiChatMessage("assistant", null, toolCalls = listOf(AiToolCallEntry("c1", function = AiToolCallFunction("fn", "{}")))),
                    AiChatMessage("tool", """{"ok":true}""", name = "fn", toolCallId = "c1")
                )
            )
        )
        expect(streamReqJson).toContain("test-model")

        var badArgsErr: KNodeException? = null
        try {
            WireJsonSupport.parseToolArgumentsObject("{bad-json", "lookup")
        } catch (err: KNodeException) {
            badArgsErr = err
        }
        expect(badArgsErr?.code).toBe("ERR_INVALID_TOOL_ARGS")

        expect(WireJsonSupport.parseToolResponseObject("plain text", "fn")["result"]?.asString()).toBe("plain text")
    }
}
