package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.catalog.ModelInfo
import com.nexustools.knode.aitooling.catalog.ModelThinkingConfig
import com.nexustools.knode.aitooling.config.AiConfigStorage
import com.nexustools.knode.aitooling.config.AiSecretStore
import com.nexustools.knode.aitooling.config.AiToolingSettingsSchema
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.ClaudeConfig
import com.nexustools.knode.aitooling.config.ConfigManager
import com.nexustools.knode.aitooling.config.CustomProviderSelection
import com.nexustools.knode.aitooling.config.CustomTargetEntry
import com.nexustools.knode.aitooling.config.GeminiConfig
import com.nexustools.knode.aitooling.config.GrokConfig
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.config.OpenAIConfig
import com.nexustools.knode.aitooling.config.PlainConfigSecretStore
import com.nexustools.knode.aitooling.config.ProviderType
import com.nexustools.knode.aitooling.config.SavedProjectSession
import com.nexustools.knode.aitooling.config.SshSessionConfig
import com.nexustools.knode.aitooling.config.getDefaultOSConfigDir
import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningLevel
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.ProviderCostSummary
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse
import com.nexustools.knode.aitooling.providers.resolveReasoningConfig
import com.nexustools.knode.aitooling.session.AiLiveChatSession
import com.nexustools.knode.aitooling.session.AiLiveChatSessionListener
import com.nexustools.knode.aitooling.session.QuickPromptChip
import com.nexustools.knode.aitooling.session.ReasoningLevelDescriptor
import com.nexustools.knode.aitooling.tools.AbstractAiTool
import com.nexustools.knode.aitooling.tools.AiPlanGateContext
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.aitooling.tools.ToolContextRule
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.stream.PassThrough
import com.nexustools.knode.schema.SchemaEvalContext

private class MemoryConfigStorage(var initialText: String? = null) : AiConfigStorage {
    var writes = 0
    override suspend fun readText(): String? = initialText
    override suspend fun writeText(content: String) {
        writes++
        initialText = content
    }
}

private class MemorySecretStore(initial: Map<String, String> = emptyMap()) : AiSecretStore {
    val map = LinkedHashMap<String, String>(initial)
    val deletedKeys = mutableListOf<String>()
    override suspend fun get(account: String): String? = map[account]
    override suspend fun set(account: String, secret: String) { map[account] = secret }
    override suspend fun delete(account: String) {
        deletedKeys.add(account)
        map.remove(account)
    }
}

private class GapHostContext(var cfg: MultiProviderClientConfig) : AiStreamClientHostContext {
    override fun getClientConfig(): MultiProviderClientConfig = cfg
}

private fun makeSseStreamResponse(vararg lines: String): ScriptedFetchResponse {
    val stream = PassThrough()
    for (line in lines) {
        stream.write(KNodeBuffer.from("$line\n"))
    }
    stream.end()
    return ScriptedFetchResponse(200, body = stream)
}

private data class GateCtx(
    var planApproved: Boolean,
    var activeTabType: String?,
    var sshConnected: Boolean,
    override val enforcePlanGate: Boolean = true,
    override val hasTaskListBeenCreated: Boolean = false,
    override val hasImplementationPlan: Boolean = false
) : AiPlanGateContext

private class EchoContextualTool(
    override val name: String = "echo_tool"
) : AbstractAiTool<GateCtx>() {
    override val category: AiToolCategory = AiToolCategory.SYSTEM
    override val icon: String = "E"
    override val description: String = "Echoes message"
    override val parameters: OpenAiToolFunctionParameters = OpenAiToolFunctionParameters(
        properties = mapOf("msg" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string")))),
        required = listOf("msg")
    )

    override fun isAvailableInContext(context: GateCtx?): Boolean =
        context?.let { it.planApproved && it.activeTabType == "editor" && it.sshConnected } ?: false

    override fun getLiveStatusLabel(partialArgs: BinaryValue, rawArgsStr: String): String =
        "Echoing $rawArgsStr"

    override fun getCompletedStatusLabel(args: BinaryValue, result: Any?): String =
        "Echoed"

    override suspend fun execute(context: GateCtx, args: BinaryValue): Any =
        mapOf("echo" to (args["msg"]?.asString() ?: ""))
}

@JestSuite("AiToolingCoverageGap")
val aiToolingCoverageGapSuite: JestSuiteNode = jestSuite("AiToolingCoverageGapTest") {

    beforeEach {
        ensureAiToolingTestPlatformInstalled()
    }

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        ModelCatalog.clearRegisteredModels()
        CostCalculator.clearRegisteredPricing()
        LmStudioAiClient.customStreamHandler = null
    }

    it("covers AppConfig full BinaryValue roundtrip, ProviderType, SavedProjectSession, SshSessionConfig, and DefaultOSConfigDir") {
        val full = AppConfig(
            activeProvider = "custom-openai",
            openai = OpenAIConfig(apiKey = "oa-k", model = "gpt-5.4", thinkingBudgetTokens = 2048),
            claude = ClaudeConfig(apiKey = "cl-k", model = "claude-4", thinkingBudgetTokens = 4096),
            gemini = GeminiConfig(apiKey = "gm-k", model = "gemini-2.5-pro"),
            grok = GrokConfig(apiKey = "gr-k", model = "grok-4"),
            customOpenAI = CustomProviderSelection(activeTargetId = "t1"),
            customClaude = CustomProviderSelection(activeTargetId = "c1"),
            customOpenAITargets = listOf(
                CustomTargetEntry("t1", "Local OAI", "http://127.0.0.1:8080/v1", "k1", "m1", contextWindow = 65536, inputCostPer1M = 1.0, outputCostPer1M = 2.0)
            ),
            customClaudeTargets = listOf(
                CustomTargetEntry("c1", "Local Claude", "http://127.0.0.1:9090", "k2", "m2")
            ),
            lmStudioTarget = CustomTargetEntry("lms", "LM Studio", "http://127.0.0.1:1234", "", "qwen2.5", contextWindow = 32768),
            lmStudioModelContextSizes = mapOf("qwen2.5" to 32768),
            customPricing = mapOf("m1" to ModelPricing(0.5, 1.5)),
            openProjects = listOf(
                SavedProjectSession(
                    id = "p1",
                    title = "Demo",
                    folderPath = "/tmp/demo",
                    isSSH = true,
                    sshConfig = SshSessionConfig("srv", 2222, "alice", "/id_ed25519", "/root")
                )
            ),
            defaultReasoningLevel = AiReasoningLevel.MAX,
            extra = mapOf("customFlag" to BinaryValue.ofBoolean(true))
        )

        expect(full.activeProviderType()).toBe(ProviderType.CUSTOM_OPENAI)
        for (pt in ProviderType.entries) {
            expect(ProviderType.fromWireId(pt.wireId)).toBe(pt)
        }
        expect(ProviderType.fromWireId("nonexistent")).toBeNull()

        val encoded = full.toBinaryValue()
        val decoded = AppConfig.fromBinaryValue(encoded)
        expect(decoded.activeProvider).toBe("custom-openai")
        expect(decoded.openai.thinkingBudgetTokens).toBe(2048)
        expect(decoded.claude.thinkingBudgetTokens).toBe(4096)
        expect(decoded.gemini.apiKey).toBe("gm-k")
        expect(decoded.customOpenAITargets.single().contextWindow).toBe(65536)
        expect(decoded.openProjects.single().sshConfig?.port).toBe(2222)
        expect(decoded.lmStudioModelContextSizes["qwen2.5"]).toBe(32768)
        expect(decoded.customPricing["m1"]?.outputCostPer1M).toBe(1.5)
        expect(decoded.extra["customFlag"]?.asBoolean()).toBe(true)

        expect(AppConfig.fromBinaryValue(BinaryValue.ofString("bad"))).toEqual(AppConfig())

        val osDir = getDefaultOSConfigDir("test-aitooling")
        expect(osDir).toContain("test-aitooling")
    }

    it("covers ConfigManager load/save/secret redaction, invalid JSON/schema errors, and SettingsSchema helpers", timeoutMs = 10_000L) {
        val secrets = MemorySecretStore(mapOf("openai.apiKey" to "stored-secret"))
        val storage = MemoryConfigStorage(null)
        val mgr = ConfigManager(storage, secrets)

        val initial = mgr.load()
        expect(initial.activeProvider).toBe("")
        expect(storage.writes).toBe(1)

        val badStorage = MemoryConfigStorage("{broken json")
        val badMgr = ConfigManager(badStorage, PlainConfigSecretStore())
        var badErr: Throwable? = null
        try {
            badMgr.load()
        } catch (t: Throwable) {
            badErr = t
        }
        expect((badErr as? KNodeException)?.code).toBe("ERR_INVALID_CONFIG")

        val secretStorage = MemoryConfigStorage(
            """{"activeProvider":"openai","openai":{"apiKey":"","model":"gpt-5.4"},"claude":{"apiKey":"keep-me","model":"claude-4"},"customExtra":42}"""
        )
        val secretStoreForHydration = MemorySecretStore(mapOf("openai.apiKey" to "stored-secret"))
        val secretMgr = ConfigManager(secretStorage, secretStoreForHydration)
        val hydrated = secretMgr.load()
        expect(hydrated.openai.apiKey).toBe("stored-secret")
        expect(hydrated.claude.apiKey).toBe("keep-me")
        expect(hydrated.extra["customExtra"]?.asInt()).toBe(42)

        secretMgr.updateConfig {
            it.copy(
                openai = it.openai.copy(apiKey = "new-openai-key"),
                claude = it.claude.copy(apiKey = "")
            )
        }
        expect(secretStoreForHydration.map["openai.apiKey"]).toBe("new-openai-key")
        expect(secretStoreForHydration.deletedKeys.contains("claude.apiKey")).toBe(true)

        val syncEmpty = AiToolingSettingsSchema.resolveSyncModelOptions(SchemaEvalContext(emptyMap()))
        expect(syncEmpty.isEmpty()).toBe(true)
        val syncWithCustom = AiToolingSettingsSchema.resolveSyncModelOptions(
            SchemaEvalContext(mapOf("activeProvider" to "openai", "defaultModel" to "my-custom-gpt"))
        )
        expect(syncWithCustom.first().value).toBe("my-custom-gpt")

        val redactedJson = AiToolingSettingsSchema.redactSecretsToJson(
            AiToolingSettingsSchema.toValueMap(hydrated)
        )
        expect(redactedJson.contains("stored-secret")).toBe(false)
    }

    it("covers dynamic adapter routing in LmStudioAiClient, ContextualToolRegistry, AiLiveChatSession, and ConfigManager deep-merge", timeoutMs = 15_000L) {
        val fakeProvider = object : BaseAIProvider() {
            override val providerId: String = "gap-custom"
            override val model: String = "gap-fb"
            override suspend fun prompt(history: List<ChatHistoryItem>, userPrompt: String, options: ProviderPromptOptions?) =
                ProviderResponse("sync:$userPrompt", 2, 1, 0.0)
            override suspend fun promptStream(history: List<ChatHistoryItem>, userPrompt: String, onToken: (String) -> Unit, options: ProviderPromptOptions?): ProviderResponse {
                onToken("stream:$userPrompt")
                return ProviderResponse("stream:$userPrompt", 2, 1, 0.0)
            }
        }
        var adapterHandled = false
        val adapter = object : CustomAiServiceAdapter {
            override val providerId: String = "gap-custom"
            override val displayName: String = "Gap Custom"
            override val defaultModel: String = "gap-model-1"
            override val defaultBaseUrl: String = "http://gap.local"
            override val requiresApiKey: Boolean = true
            override val supportsBaseUrl: Boolean = true
            override val fallbackModels: List<ModelInfo> = listOf(
                ModelInfo(
                    id = "gap-fb",
                    name = "Gap Fallback",
                    contextWindow = 8192,
                    inputCostPer1M = 0.1,
                    outputCostPer1M = 0.2,
                    thinking = ModelThinkingConfig("reasoning", listOf("low", "high"), "low")
                )
            )
            override fun resolveApiKey(config: MultiProviderClientConfig): String = "gap-key"
            override fun createProvider(config: AppConfig): BaseAIProvider = fakeProvider
            override suspend fun fetchModels(apiKey: String?, baseUrl: String?, config: MultiProviderClientConfig?): List<ModelInfo> =
                listOf(ModelInfo(id = "gap-live", name = "Gap Live", contextWindow = 16384, inputCostPer1M = 0.2, outputCostPer1M = 0.4))
            override suspend fun streamToolChatCompletion(
                payload: AiStreamRequestPayload,
                config: MultiProviderClientConfig,
                onEvent: suspend (AiStreamEvent) -> Unit,
                signal: KNodeAbortSignal?,
                fetchModule: KNodeFetchModule
            ): Boolean {
                adapterHandled = true
                onEvent(AiStreamEvent.Delta(content = "Adapter OK"))
                onEvent(AiStreamEvent.Done)
                return true
            }
        }

        ProviderFactory.registerCustomProvider(adapter)
        expect(ProviderFactory.getRegisteredCustomProviders().any { it.providerId == "gap-custom" }).toBe(true)
        expect(ModelCatalog.getFallbackModels("gap-custom").single().id).toBe("gap-fb")
        expect(ModelCatalog.fetchAvailableModels("gap-custom").single().id).toBe("gap-live")

        val ctx = GapHostContext(MultiProviderClientConfig(activeProvider = "gap-custom"))
        val client = LmStudioAiClient(state = ctx)
        expect(client.getBaseUrl()).toBe("http://gap.local")
        expect(client.getApiKey()).toBe("gap-key")
        expect(client.getProviderDisplayName()).toBe("Gap Custom")
        expect(client.fetchAvailableModels()).toEqual(listOf("gap-live"))

        val events = mutableListOf<AiStreamEvent>()
        client.streamChatCompletion(listOf(AiChatMessage("user", "hi")), AiReasoningMode.MEDIUM, onEvent = { events.add(it) })
        expect(adapterHandled).toBe(true)
        expect((events.first() as AiStreamEvent.Delta).content).toBe("Adapter OK")

        // ContextualToolRegistry rules & execution
        val tool = EchoContextualTool()
        val registry = ContextualToolRegistry<GateCtx>(listOf(tool))
        val disallowedCtx = GateCtx(planApproved = false, activeTabType = "chat", sshConnected = false)
        val allowedCtx = GateCtx(planApproved = true, activeTabType = "editor", sshConnected = true, hasImplementationPlan = true)

        expect(registry.getTool("echo_tool")).toBeNotNull()
        expect(registry.getAiTool("echo_tool")).toBeNotNull()
        expect(registry.getAllTools().size).toBe(1)
        expect(registry.getActiveToolNames(disallowedCtx).isEmpty()).toBe(true)
        expect(registry.getActiveToolNames(allowedCtx)).toEqual(listOf("echo_tool"))
        expect(registry.buildToolsPromptSection(allowedCtx)).toContain("echo_tool")

        var disabledCode: String? = null
        try {
            registry.executeTool("echo_tool", disallowedCtx, BinaryValue.ofObject(emptyMap()))
        } catch (err: KNodeException) {
            disabledCode = err.code
        }
        expect(disabledCode).toBe("ERR_TOOL_UNAVAILABLE")

        val okRes = registry.executeTool("echo_tool", allowedCtx, BinaryValue.ofObject(mapOf("msg" to BinaryValue.ofString("hi")))) as Map<*, *>
        expect(okRes["echo"]).toBe("hi")

        registry.unregisterTool("echo_tool")
        expect(registry.getTool("echo_tool")).toBeNull()

        val extraRule = ToolContextRule<GateCtx>(whenPredicate = { it.sshConnected })
        registry.registerTool(
            Tool(
                name = "plain_tool",
                description = "Plain",
                jsonSchema = OpenAiToolFunctionParameters().toBinaryValue(),
                executor = { _, _ -> "ok" }
            ),
            rule = extraRule
        )
        expect(registry.getOpenAiToolsSchema(allowedCtx).single().function.name).toBe("plain_tool")

        expect(resolveReasoningConfig("none").maxReasoningTokens).toBe(0)
        expect(resolveReasoningConfig("xhigh").claudeThinkingType).toBe("enabled")
        expect(CostCalculator.calculateCost("unknown-model", 1000, 500).totalCostUSD).toBe(0.0)

        val chip = QuickPromptChip(label = "Summarize", prompt = "Summarize this", title = "Summarize")
        val desc = ReasoningLevelDescriptor(level = AiReasoningLevel.MAX, title = "Max", desc = "Deep reasoning", badge = "MAX")
        val summary = ProviderCostSummary(10, 20, 0.05)
        expect(chip.label).toBe("Summarize")
        expect(desc.badge).toBe("MAX")
        expect(summary.accumulatedCostUSD).toBe(0.05)

        val listener = object : AiLiveChatSessionListener {}
        listener.onStatusChanged("idle")
        listener.onError("Provider", "err")

        // AiLiveChatSession failing tool + BinaryValue previewBase64 omission
        val failingTool = Tool<GateCtx>(
            name = "fail_or_binary",
            description = "Fails or returns BinaryValue",
            jsonSchema = OpenAiToolFunctionParameters().toBinaryValue(),
            executor = { args, _ ->
                if (args["fail"]?.asBoolean() == true) {
                    throw KNodeException("boom", code = "ERR_TEST_TOOL")
                }
                BinaryObjectCodec.valueToJson(
                    BinaryValue.ofObject(mapOf("previewBase64" to BinaryValue.ofString("PNG_DATA"), "ok" to BinaryValue.ofBoolean(true)))
                )
            }
        )
        val sessionRegistry = ContextualToolRegistry<GateCtx>()
        sessionRegistry.registerTool(failingTool)

        var turnCount = 0
        val sessionClient = LmStudioAiClient(
            state = GapHostContext(MultiProviderClientConfig(activeProvider = "lmstudio", lmStudioUrl = "http://127.0.0.1:1234", aiModel = "m")),
            toolsSchemaGetter = { sessionRegistry.getOpenAiToolsSchema(allowedCtx) },
            fetchModule = ScriptedFetchModule { _, _ ->
                turnCount++
                when (turnCount) {
                    1 -> makeSseStreamResponse(
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"tc_f\",\"function\":{\"name\":\"fail_or_binary\",\"arguments\":\"{\\\"fail\\\":true}\"}}]}}]}",
                        "data: [DONE]"
                    )
                    2 -> makeSseStreamResponse(
                        "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"tc_b\",\"function\":{\"name\":\"fail_or_binary\",\"arguments\":\"{\\\"fail\\\":false}\"}}]}}]}",
                        "data: [DONE]"
                    )
                    else -> makeSseStreamResponse(
                        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"final thought\",\"content\":\"All done\"}}]}",
                        "data: [DONE]"
                    )
                }
            }
        )
        var failedName = ""
        var finishedReasoning = ""
        val liveSession = AiLiveChatSession(
            state = allowedCtx,
            aiClient = sessionClient,
            toolRegistry = sessionRegistry,
            defaultReasoningLevel = AiReasoningLevel.MEDIUM,
            listener = object : AiLiveChatSessionListener {
                override fun onToolFailed(toolCallId: String, toolName: String, errorMessage: String) {
                    failedName = "$toolName:$errorMessage"
                }

                override fun onReasoningUpdated(thinkingText: String, reasoningMode: String, isFinished: Boolean) {
                    if (isFinished) finishedReasoning = thinkingText
                }
            }
        )
        liveSession.sendMessage(reasoningMode = AiReasoningMode.MEDIUM, text = "Run checks")
        expect(failedName).toContain("fail_or_binary:boom")
        expect(finishedReasoning).toBe("final thought")

        // Pre-aborted signal returns immediately
        val preAborted = KNodeAbortController().also { it.abort() }
        val abortedEvs = mutableListOf<AiStreamEvent>()
        sessionClient.streamChatCompletion(listOf(AiChatMessage("user", "hi")), AiReasoningMode.NONE, onEvent = { abortedEvs.add(it) }, signal = preAborted.signal)
        expect(abortedEvs.isEmpty()).toBe(true)

        // ConfigManager updateConfig(Map) deep-merge + validation failure
        val rawStorage = MemoryConfigStorage(
            """{"activeProvider":"lmstudio","customPricing":{"mA":{"inputCostPer1M":1.0,"outputCostPer1M":2.0}},"lmStudioModelContextSizes":{"qwen":32768},"openProjects":[{"id":"p1","title":"P1","folderPath":"/p1"}],"extraFlag":99}"""
        )
        val mgr = ConfigManager(rawStorage, PlainConfigSecretStore())
        val loaded = mgr.load()
        expect(loaded.customPricing["mA"]?.outputCostPer1M).toBe(2.0)
        expect(loaded.openProjects.single().title).toBe("P1")

        val merged = mgr.updateConfig(
            mapOf(
                "openai" to mapOf("apiKey" to "sk-merged", "model" to "gpt-5.4"),
                "claude" to mapOf("model" to "claude-4"),
                "grok" to mapOf("model" to "grok-4"),
                "gemini" to mapOf("apiKey" to "gm-merged", "model" to "gemini-2.5-pro"),
                "customPricing" to mapOf("mB" to mapOf("inputCostPer1M" to 0.5, "outputCostPer1M" to 1.5)),
                "lmStudioModelContextSizes" to mapOf("mB" to 16384),
                "customExtraStr" to "hello"
            )
        )
        expect(merged.openai.apiKey).toBe("sk-merged")
        expect(merged.gemini.apiKey).toBe("gm-merged")
        expect(merged.customPricing["mB"]?.inputCostPer1M).toBe(0.5)
        expect(merged.lmStudioModelContextSizes["mB"]).toBe(16384)
        expect(merged.extra["customExtraStr"]?.asString()).toBe("hello")

        expect.suspending {
            mgr.updateConfig(mapOf("lmStudioTarget" to mapOf("id" to "lms", "baseUrl" to "ftp://invalid")))
        }.rejects.toThrow(KNodeException::class)

        val baseMap = AiToolingSettingsSchema.toValueMap(merged)
        for (prov in listOf("openai", "claude", "gemini", "grok", "lmstudio", "custom-openai", "custom-claude", "custom-x")) {
            val synced = AiToolingSettingsSchema.fromValueMap(
                baseMap + mapOf("activeProvider" to prov, "defaultModel" to "synced-model-$prov")
            )
            expect(synced.activeProvider).toBe(prov)
            expect(AiToolingSettingsSchema.resolveSyncModelOptions(SchemaEvalContext(mapOf("activeProvider" to prov, "defaultModel" to "synced-model-$prov"))).isNotEmpty()).toBe(true)
        }
    }
}
