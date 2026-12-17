package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.auth.GoogleOAuthManager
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
import com.nexustools.knode.aitooling.config.GeminiOAuthTokens
import com.nexustools.knode.aitooling.config.GrokConfig
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.config.OpenAIConfig
import com.nexustools.knode.aitooling.config.PlainConfigSecretStore
import com.nexustools.knode.aitooling.config.ProviderType
import com.nexustools.knode.aitooling.config.SavedProjectSession
import com.nexustools.knode.aitooling.config.SshSessionConfig
import com.nexustools.knode.aitooling.config.getDefaultOSConfigDir
import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.engine.EngineQueue
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningLevel
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AiToolCallEntry
import com.nexustools.knode.aitooling.providers.AiToolCallFunction
import com.nexustools.knode.aitooling.providers.BaseAIProvider
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.ChatImageAttachment
import com.nexustools.knode.aitooling.providers.ClaudeProvider
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.CustomClaudeProvider
import com.nexustools.knode.aitooling.providers.CustomOpenAIProvider
import com.nexustools.knode.aitooling.providers.GeminiProvider
import com.nexustools.knode.aitooling.providers.GrokProvider
import com.nexustools.knode.aitooling.providers.LMStudioProvider
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.OpenAIProvider
import com.nexustools.knode.aitooling.providers.ProviderCostSummary
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.resolveReasoningConfig
import com.nexustools.knode.aitooling.session.AiLiveChatSession
import com.nexustools.knode.aitooling.session.AiLiveChatSessionListener
import com.nexustools.knode.aitooling.session.QuickPromptChip
import com.nexustools.knode.aitooling.session.ReasoningLevelDescriptor
import com.nexustools.knode.aitooling.tools.AbstractAiTool
import com.nexustools.knode.aitooling.tools.AiPlanGateContext
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunction
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.OpenAiToolSchema
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.aitooling.tools.ToolContextRule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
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

    it("covers AppConfig full BinaryValue roundtrip, ProviderType, SavedProjectSession, SshSessionConfig, and DefaultOSConfigDir") {
        val full = AppConfig(
            activeProvider = "custom-openai",
            openai = OpenAIConfig(apiKey = "oa-k", model = "gpt-5.4", thinkingBudgetTokens = 2048),
            claude = ClaudeConfig(apiKey = "cl-k", model = "claude-4", thinkingBudgetTokens = 4096),
            gemini = GeminiConfig(
                apiKey = "gm-k",
                model = "gemini-2.5-pro",
                oauthTokens = GeminiOAuthTokens(accessToken = "acc", refreshToken = "ref", expiryDate = 1_800_000_000_000L)
            ),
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
        expect(decoded.gemini.oauthTokens?.refreshToken).toBe("ref")
        expect(decoded.customOpenAITargets.single().contextWindow).toBe(65536)
        expect(decoded.openProjects.single().sshConfig?.port).toBe(2222)
        expect(decoded.lmStudioModelContextSizes["qwen2.5"]).toBe(32768)
        expect(decoded.customPricing["m1"]?.outputCostPer1M).toBe(1.5)
        expect(decoded.extra["customFlag"]?.asBoolean()).toBe(true)

        // Non-object BinaryValue falls back to defaults
        expect(AppConfig.fromBinaryValue(BinaryValue.ofString("bad"))).toEqual(AppConfig())

        val osDir = getDefaultOSConfigDir("test-aitooling")
        expect(osDir).toContain("test-aitooling")
    }

    it("covers ConfigManager load/save/secret redaction, invalid JSON/schema errors, and SettingsSchema helpers", timeoutMs = 10_000L) {
        val secrets = MemorySecretStore(mapOf("openai.apiKey" to "stored-secret"))
        val storage = MemoryConfigStorage(null)
        val mgr = ConfigManager(storage, secrets)

        // Initial blank config triggers default save
        val initial = mgr.load()
        expect(initial.activeProvider).toBe("")
        expect(storage.writes).toBe(1)

        // Invalid JSON throws ERR_INVALID_CONFIG
        val badStorage = MemoryConfigStorage("{broken json")
        val badMgr = ConfigManager(badStorage, PlainConfigSecretStore())
        var badErr: Throwable? = null
        try {
            badMgr.load()
        } catch (t: Throwable) {
            badErr = t
        }
        expect((badErr as? KNodeException)?.code).toBe("ERR_INVALID_CONFIG")

        // Roundtrip with external secret store extracts and injects secrets, deleting blank keys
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

        // SettingsSchema sync options & redaction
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

    it("covers ModelCatalog and ProviderFactory across built-in, custom adapter, HTTP error, and unknown providers", timeoutMs = 10_000L) {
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

            override fun createProvider(config: AppConfig, oauthManager: GoogleOAuthManager?): BaseAIProvider =
                CustomOpenAIProvider("http://gap.local", "k", "gap-fb")

            override suspend fun fetchModels(apiKey: String?, baseUrl: String?, config: MultiProviderClientConfig?): List<ModelInfo> =
                listOf(ModelInfo(id = "gap-live", name = "Gap Live", contextWindow = 16384, inputCostPer1M = 0.2, outputCostPer1M = 0.4))
        }

        ProviderFactory.registerCustomProvider(adapter)
        try {
            expect(ProviderFactory.getRegisteredCustomProviders().any { it.providerId == "gap-custom" }).toBe(true)
            expect(ModelCatalog.getFallbackModels("gap-custom").single().id).toBe("gap-fb")
            expect(ModelCatalog.getFallbackModels("totally-unknown-provider").single().id).toBe("default-model")

            val liveCustom = ModelCatalog.fetchAvailableModels("gap-custom")
            expect(liveCustom.single().id).toBe("gap-live")

            // Built-in providers via ScriptedFetchModule (200 and 500 error fallback)
            val fetchOk = ScriptedFetchModule { url, _ ->
                when {
                    url.contains("api.openai.com") -> ScriptedFetchResponse(200, textPayload = """{"data":[{"id":"o3-mini"},{"id":"text-embedding-3"}]}""")
                    url.contains("api.anthropic.com") -> ScriptedFetchResponse(200, textPayload = """{"data":[{"id":"claude-5-test","display_name":"Claude 5"}]}""")
                    url.contains("generativelanguage.googleapis.com") -> ScriptedFetchResponse(200, textPayload = """{"models":[{"name":"models/gemini-3.5-pro","displayName":"Gem 3.5","inputTokenLimit":524288,"supportedGenerationMethods":["generateContent"]}]}""")
                    url.contains("api.x.ai") -> ScriptedFetchResponse(200, textPayload = """{"data":[{"id":"grok-4-turbo"}]}""")
                    else -> ScriptedFetchResponse(200, textPayload = """{"data":[{"id":"local-llama"}]}""")
                }
            }
            expect(ModelCatalog.fetchAvailableModels("openai", apiKey = "k", fetchModule = fetchOk).any { it.id == "o3-mini" }).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("claude", apiKey = "k", fetchModule = fetchOk).any { it.id == "claude-5-test" }).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("gemini", apiKey = "k", fetchModule = fetchOk).any { it.id == "gemini-3.5-pro" }).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("grok", apiKey = "k", fetchModule = fetchOk).any { it.id == "grok-4-turbo" }).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("lmstudio", baseUrl = "http://127.0.0.1:1234", fetchModule = fetchOk).any { it.id == "local-llama" }).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("custom-openai", apiKey = "k", baseUrl = "http://local:8080/v1", fetchModule = fetchOk).any { it.id == "local-llama" }).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("lmstudio", baseUrl = "").isEmpty()).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("custom-openai", baseUrl = "").isEmpty()).toBe(true)

            val fetchErr = ScriptedFetchModule { _, _ -> ScriptedFetchResponse(503, textPayload = "unavailable") }
            expect(ModelCatalog.fetchAvailableModels("openai", apiKey = "k", fetchModule = fetchErr).isNotEmpty()).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("claude", apiKey = "k", fetchModule = fetchErr).isNotEmpty()).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("gemini", apiKey = "k", fetchModule = fetchErr).isNotEmpty()).toBe(true)
            expect(ModelCatalog.fetchAvailableModels("grok", apiKey = "k", fetchModule = fetchErr).isNotEmpty()).toBe(true)

            // ProviderFactory creates every supported type
            val cfg = AppConfig(
                activeProvider = "lmstudio",
                openai = OpenAIConfig("k", "gpt-5.4"),
                claude = ClaudeConfig("k", "claude-4"),
                gemini = GeminiConfig("k", "gemini-2.5-flash"),
                grok = GrokConfig("k", "grok-4"),
                customOpenAITargets = listOf(CustomTargetEntry("1", "c1", "http://127.0.0.1:11434/v1", "", "m1")),
                customClaudeTargets = listOf(CustomTargetEntry("2", "c2", "http://127.0.0.1:9999", "", "m2")),
                lmStudioTarget = CustomTargetEntry("lms", "LMS", "http://127.0.0.1:1234", "", "local")
            )
            for (pid in listOf("default", "lmstudio", "openai", "claude", "gemini", "gemini-googleone", "grok", "custom-openai", "custom-claude", "gap-custom")) {
                val p = ProviderFactory.createProvider(cfg.copy(activeProvider = pid), fetchModule = fetchOk)
                expect(p.model.isNotEmpty()).toBe(true)
            }
            var badProviderErr: Throwable? = null
            try {
                ProviderFactory.createProvider(cfg.copy(activeProvider = "invalid-id"), fetchModule = fetchOk)
            } catch (t: Throwable) {
                badProviderErr = t
            }
            expect((badProviderErr as? KNodeException)?.code).toBe("ERR_UNSUPPORTED_PROVIDER")
        } finally {
            expect(ProviderFactory.unregisterCustomProvider("gap-custom")).toBe(true)
        }
    }

    it("covers direct providers prompt/promptStream, SSE streams, HTTP errors, Gemini OAuth quota backoff, and cost tracking", timeoutMs = 15_000L) {
        val imgHistory = listOf(
            ChatHistoryItem("system", "Be concise"),
            ChatHistoryItem("user", "Inspect", listOf(ChatImageAttachment("image/png", "AAAA"))),
            ChatHistoryItem("assistant", "OK")
        )

        // 1. LMStudioProvider prompt, stream + reasoning tokens, HTTP errors, malformed SSE
        val lmsFetch = ScriptedFetchModule { _, init ->
            val bodyStr = (init.body as? KNodeBuffer)?.toString().orEmpty()
            if (bodyStr.contains("\"stream\":true")) {
                makeSseStreamResponse(
                    "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"think\",\"content\":\"Hel\"}}]}",
                    "data: {\"choices\":[{\"delta\":{\"content\":\"lo\"}}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5}}",
                    "data: [DONE]"
                )
            } else {
                ScriptedFetchResponse(200, textPayload = """{"choices":[{"message":{"content":"Direct OK"}}],"usage":{"prompt_tokens":4,"completion_tokens":2}}""")
            }
        }
        val lms = LMStudioProvider("http://127.0.0.1:1234", "qwen:high", mapOf("qwen:high" to ModelPricing(1.0, 2.0)), lmsFetch)
        lms.setReasoningMode(AiReasoningMode.MEDIUM)
        expect(lms.getReasoningMode()).toBe(AiReasoningMode.MEDIUM)
        val lmsDirect = lms.prompt(imgHistory, "hi")
        expect(lmsDirect.text).toBe("Direct OK")
        val reasoningToks = mutableListOf<String>()
        val streamToks = mutableListOf<String>()
        val lmsStream = lms.promptStream(
            imgHistory,
            "hi",
            onToken = { streamToks.add(it) },
            options = ProviderPromptOptions(reasoningMode = AiReasoningMode.LOW, onReasoningToken = { reasoningToks.add(it) })
        )
        expect(lmsStream.text).toBe("Hello")
        expect(reasoningToks).toEqual(listOf("think"))
        expect(lms.getCostSummary().accumulatedInputTokens).toBe(14)
        expect(lms.getCostPromptContext().contains("14")).toBe(true)

        // 2. OpenAIProvider, CustomOpenAIProvider, GrokProvider, ClaudeProvider, CustomClaudeProvider
        val oaiFetch = ScriptedFetchModule { _, init ->
            val bodyStr = (init.body as? KNodeBuffer)?.toString().orEmpty()
            if (bodyStr.contains("\"stream\":true")) {
                makeSseStreamResponse(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"OAI\"}}],\"usage\":{\"prompt_tokens\":3,\"completion_tokens\":2}}",
                    "data: [DONE]"
                )
            } else {
                ScriptedFetchResponse(200, textPayload = """{"choices":[{"message":{"content":"OAI-sync"}}],"usage":{"prompt_tokens":5,"completion_tokens":3}}""")
            }
        }
        val oai = OpenAIProvider("sk-test", "gpt-5.4:medium", fetchModule = oaiFetch)
        expect(oai.prompt(imgHistory, "q").text).toBe("OAI-sync")
        expect(oai.promptStream(imgHistory, "q", onToken = {}).text).toBe("OAI")

        val customOai = CustomOpenAIProvider("http://127.0.0.1:11434/v1", "", "local-m", fetchModule = oaiFetch)
        expect(customOai.prompt(imgHistory, "q").text).toBe("OAI-sync")
        expect(customOai.promptStream(imgHistory, "q", onToken = {}).text).toBe("OAI")

        val grok = GrokProvider("xai-key", "grok-4", fetchModule = oaiFetch)
        expect(grok.prompt(imgHistory, "q").text).toBe("OAI-sync")

        val claudeFetch = ScriptedFetchModule { _, init ->
            val bodyStr = (init.body as? KNodeBuffer)?.toString().orEmpty()
            if (bodyStr.contains("\"stream\":true")) {
                makeSseStreamResponse(
                    "data: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":7}}}",
                    "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"hmm\"}}",
                    "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Claude-SSE\"}}",
                    "data: {\"type\":\"message_delta\",\"usage\":{\"output_tokens\":4}}"
                )
            } else {
                ScriptedFetchResponse(200, textPayload = """{"content":[{"type":"text","text":"Claude-sync"}],"usage":{"input_tokens":6,"output_tokens":3}}""")
            }
        }
        val claude = ClaudeProvider("sk-ant", "claude-sonnet-4-6:high", fetchModule = claudeFetch)
        expect(claude.prompt(imgHistory, "q").text).toBe("Claude-sync")
        val claudeThink = mutableListOf<String>()
        val claudeStream = claude.promptStream(imgHistory, "q", onToken = {}, options = ProviderPromptOptions(onReasoningToken = { claudeThink.add(it) }))
        expect(claudeStream.text).toBe("Claude-SSE")
        expect(claudeThink).toEqual(listOf("hmm"))

        val customClaude = CustomClaudeProvider("http://127.0.0.1:8081", "", "claude-local", fetchModule = claudeFetch)
        expect(customClaude.prompt(imgHistory, "q").text).toBe("Claude-sync")

        // 3. GeminiProvider OAuth quota exhaustion -> fallback to API key + streaming
        val gemFetch = ScriptedFetchModule { url, init ->
            val hasBearer = init.headers["Authorization"]?.startsWith("Bearer ") == true
            if (hasBearer) {
                ScriptedFetchResponse(429, textPayload = """{"error":{"message":"RESOURCE_EXHAUSTED quota"}}""")
            } else if (url.contains("streamGenerateContent")) {
                makeSseStreamResponse(
                    "data: {\"candidates\":[{\"content\":{\"parts\":[{\"thought\":true,\"text\":\"g-think\"},{\"text\":\"Gem-SSE\"}]}}],\"usageMetadata\":{\"promptTokenCount\":9,\"candidatesTokenCount\":5}}"
                )
            } else {
                ScriptedFetchResponse(200, textPayload = """{"candidates":[{"content":{"parts":[{"text":"Gem-sync"}]}}],"usageMetadata":{"promptTokenCount":8,"candidatesTokenCount":4}}""")
            }
        }
        val oauthMgr = GoogleOAuthManager(clientId = "cid", clientSecret = "csecret", fetchModule = gemFetch)
        val gem = GeminiProvider(
            GeminiConfig(
                apiKey = "gem-api-key",
                model = "gemini-2.5-pro:high",
                oauthTokens = GeminiOAuthTokens("fresh-tok", "ref", expiryDate = 4_000_000_000_000L)
            ),
            oauthManager = oauthMgr,
            fetchModule = gemFetch
        )
        // OAuth fails 429 -> marks quota reset time -> falls back to apiKey
        expect(gem.prompt(imgHistory, "q").text).toBe("Gem-sync")
        val gemThink = mutableListOf<String>()
        val gemStream = gem.promptStream(imgHistory, "q", onToken = {}, options = ProviderPromptOptions(onReasoningToken = { gemThink.add(it) }))
        expect(gemStream.text).toBe("Gem-SSE")
        expect(gemThink).toEqual(listOf("g-think"))

        // Malformed SSE and HTTP error paths
        val errFetch = ScriptedFetchModule { _, _ -> ScriptedFetchResponse(500, textPayload = "internal err") }
        val errLms = LMStudioProvider("http://127.0.0.1:1234", fetchModule = errFetch)
        var httpErrCode: String? = null
        try {
            errLms.promptStream(emptyList(), "x", onToken = {})
        } catch (err: KNodeException) {
            httpErrCode = err.code
        }
        expect(httpErrCode).toBe("ERR_HTTP_500")
    }

    it("covers LmStudioAiClient streaming across OpenAI, Claude, Gemini, error, and model discovery paths", timeoutMs = 15_000L) {
        val sampleTools = listOf(
            OpenAiToolSchema(
                function = OpenAiToolFunction(
                    name = "ping",
                    description = "Ping",
                    parameters = OpenAiToolFunctionParameters(
                        properties = mapOf("x" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))))
                    )
                )
            )
        )
        val toolMessages = listOf(
            AiChatMessage(role = "system", content = "Sys"),
            AiChatMessage(role = "user", content = "Run ping"),
            AiChatMessage(
                role = "assistant",
                content = "Calling",
                toolCalls = listOf(AiToolCallEntry(id = "call_1", function = AiToolCallFunction("ping", """{"x":"1"}""")))
            ),
            AiChatMessage(role = "tool", name = "ping", toolCallId = "call_1", content = """{"ok":true}""")
        )

        val streamFetch = ScriptedFetchModule { url, _ ->
            when {
                url.endsWith("/v1/models") -> ScriptedFetchResponse(200, textPayload = """{"data":[{"id":"qwen-coder"}]}""")
                url.contains("/v1/messages") -> makeSseStreamResponse(
                    "data: {\"type\":\"content_block_start\",\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"ping\"}}",
                    "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"x\\\":\\\"2\\\"}\"}}",
                    "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"Done\"}}",
                    "data: [DONE]"
                )
                url.contains("generativelanguage.googleapis.com") -> makeSseStreamResponse(
                    "data: {\"candidates\":[{\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"ping\",\"args\":{\"x\":\"3\"}}},{\"text\":\"GemDone\"}]}}]}"
                )
                else -> makeSseStreamResponse(
                    "data: {\"choices\":[{\"delta\":{\"reasoning\":\"r1\",\"tool_calls\":[{\"index\":0,\"id\":\"tc0\",\"function\":{\"name\":\"ping\",\"arguments\":\"{}\"}}],\"content\":\"Ok\"}}]}",
                    "data: [DONE]"
                )
            }
        }

        val ctx = GapHostContext(
            MultiProviderClientConfig(
                activeProvider = "lmstudio",
                lmStudioUrl = "http://127.0.0.1:1234",
                aiModel = "qwen-coder",
                claudeApiKey = "ant-key",
                claudeModel = "claude-sonnet-4-6",
                geminiApiKey = "gem-key",
                geminiModel = "gemini-2.5-flash"
            )
        )
        val client = LmStudioAiClient(
            state = ctx,
            toolsSchemaGetter = { sampleTools },
            systemPromptBuilder = { _, mode -> "Mode=${mode.wireValue}" },
            fetchModule = streamFetch
        )

        expect(client.fetchAvailableModels()).toEqual(listOf("qwen-coder"))

        val events = mutableListOf<AiStreamEvent>()
        client.streamChatCompletion(toolMessages, AiReasoningMode.MEDIUM, onEvent = { events.add(it) })
        expect(events.any { it is AiStreamEvent.Done }).toBe(true)

        // Switch to Claude
        ctx.cfg = ctx.cfg.copy(activeProvider = "claude")
        events.clear()
        client.streamChatCompletion(toolMessages, AiReasoningMode.MAX, onEvent = { events.add(it) })
        expect(events.any { it is AiStreamEvent.Delta && it.toolCalls.isNotEmpty() }).toBe(true)

        // Switch to Gemini
        ctx.cfg = ctx.cfg.copy(activeProvider = "gemini")
        events.clear()
        client.streamChatCompletion(toolMessages, AiReasoningMode.LOW, onEvent = { events.add(it) })
        expect(events.any { it is AiStreamEvent.Delta && it.content == "GemDone" }).toBe(true)

        // Blank Claude key emits Error event without throwing
        ctx.cfg = ctx.cfg.copy(activeProvider = "claude", claudeApiKey = "")
        events.clear()
        client.streamChatCompletion(toolMessages, AiReasoningMode.NONE, onEvent = { events.add(it) })
        expect(events.firstOrNull() is AiStreamEvent.Error).toBe(true)
    }

    it("covers ContextualToolRegistry rules, EngineQueue, ReasoningConfig, CostCalculator, and LiveSession models", timeoutMs = 10_000L) {
        val tool = EchoContextualTool()
        val registry = ContextualToolRegistry<GateCtx>(listOf(tool))
        val disallowedCtx = GateCtx(planApproved = false, activeTabType = "chat", sshConnected = false)
        val allowedCtx = GateCtx(
            planApproved = true,
            activeTabType = "editor",
            sshConnected = true,
            hasImplementationPlan = true
        )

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

        // Rule merging & plain Tool registration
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

        // EngineQueue & Reasoning & Cost & Session value objects
        val engineProviderFetch = ScriptedFetchModule { _, _ ->
            ScriptedFetchResponse(200, textPayload = """{"choices":[{"message":{"content":"Queue OK"}}],"usage":{"prompt_tokens":2,"completion_tokens":1}}""")
        }
        val queue = EngineQueue(LMStudioProvider("http://127.0.0.1:1234", fetchModule = engineProviderFetch))
        queue.setProvider(OpenAIProvider("sk-q", "gpt-5.4", fetchModule = engineProviderFetch))
        expect(queue.prompt(emptyList(), "ping")).toBe("Queue OK")

        expect(resolveReasoningConfig("none").maxReasoningTokens).toBe(0)
        expect(resolveReasoningConfig("xhigh").claudeThinkingType).toBe("enabled")
        expect(CostCalculator.calculateCost("unknown-model", 1000, 500).totalCostUSD).toBe(0.0)

        val chip = QuickPromptChip(label = "Summarize", prompt = "Summarize this", title = "Summarize")
        val desc = ReasoningLevelDescriptor(
            level = AiReasoningLevel.MAX,
            title = "Max",
            desc = "Deep reasoning",
            badge = "MAX"
        )
        val summary = ProviderCostSummary(10, 20, 0.05)
        expect(chip.label).toBe("Summarize")
        expect(desc.badge).toBe("MAX")
        expect(summary.accumulatedCostUSD).toBe(0.05)

        val listener = object : AiLiveChatSessionListener {}
        listener.onStatusChanged("idle")
        listener.onError("Provider", "err")

        // KNodeAbortSignal pass-through coverage on LmStudioAiClient custom handler
        val sigCtrl = KNodeAbortController()
        expect(sigCtrl.signal.aborted).toBe(false)
        val payload = AiStreamRequestPayload(model = "m", messages = emptyList(), stream = true)
        expect(payload.model).toBe("m")

        // AiLiveChatSession: failing tool, BinaryValue previewBase64 omission, and reasoning finish callback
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
    }

    it("covers LmStudioAiClient HTTP/SSE/network errors & customStreamHandler, ConfigManager updateConfig(Map) deep-merge, and SettingsSchema reactive sync", timeoutMs = 15_000L) {
        // 1. LmStudioAiClient error, malformed SSE, HTTP 500, missing Gemini creds, abort, and customStreamHandler
        val cfgCtx = GapHostContext(
            MultiProviderClientConfig(
                activeProvider = "openai",
                openaiApiKey = "k-oa",
                openaiModel = "gpt-5.4",
                claudeApiKey = "k-cl",
                claudeModel = "claude-4",
                geminiApiKey = "",
                geminiModel = "gemini-2.5-flash",
                lmStudioUrl = "http://127.0.0.1:1234"
            )
        )
        var fetchMode = "malformed"
        val errClient = LmStudioAiClient(
            state = cfgCtx,
            fetchModule = ScriptedFetchModule { url, _ ->
                when (fetchMode) {
                    "throw" -> throw KNodeException("network unreachable", code = "ERR_NET")
                    "http500" -> ScriptedFetchResponse(500, textPayload = "server down")
                    "apiError" -> when {
                        url.contains("/v1/messages") -> makeSseStreamResponse("""data: {"type":"error","error":{"message":"cl-api-err"}}""")
                        url.contains("generativelanguage") -> makeSseStreamResponse("""data: {"error":{"message":"gm-api-err"}}""")
                        else -> makeSseStreamResponse("""data: {"error":{"message":"oa-api-err"}}""")
                    }
                    else -> makeSseStreamResponse("data: {not-json")
                }
            }
        )

        suspend fun captureError(mode: String, provider: String): String {
            fetchMode = mode
            cfgCtx.cfg = cfgCtx.cfg.copy(activeProvider = provider)
            val evs = mutableListOf<AiStreamEvent>()
            errClient.streamChatCompletion(listOf(AiChatMessage("user", "hi")), AiReasoningMode.NONE, onEvent = { evs.add(it) })
            return (evs.firstOrNull { it is AiStreamEvent.Error } as? AiStreamEvent.Error)?.message.orEmpty()
        }

        // OpenAI, Claude, Gemini malformed JSON + API errors + HTTP 500 + network throws
        expect(captureError("malformed", "openai")).toContain("Malformed SSE")
        expect(captureError("apiError", "openai")).toContain("oa-api-err")
        expect(captureError("http500", "openai")).toContain("HTTP 500")
        expect(captureError("throw", "openai")).toContain("Cannot connect")

        expect(captureError("malformed", "claude")).toContain("Malformed Claude SSE")
        expect(captureError("apiError", "claude")).toContain("cl-api-err")
        expect(captureError("http500", "claude")).toContain("Claude HTTP 500")
        expect(captureError("throw", "claude")).toContain("Claude error")

        // Missing Gemini key + OAuth
        expect(captureError("malformed", "gemini")).toContain("Google Gemini API Key")
        cfgCtx.cfg = cfgCtx.cfg.copy(geminiApiKey = "gm-k")
        expect(captureError("malformed", "gemini")).toContain("Malformed Gemini SSE")
        expect(captureError("apiError", "gemini")).toContain("gm-api-err")
        expect(captureError("http500", "gemini")).toContain("Gemini HTTP 500")
        expect(captureError("throw", "gemini")).toContain("Gemini stream error")

        // fetchAvailableModels HTTP 500 & throw fallback
        cfgCtx.cfg = cfgCtx.cfg.copy(activeProvider = "lmstudio")
        fetchMode = "http500"
        expect(errClient.fetchAvailableModels().isNotEmpty()).toBe(true)
        fetchMode = "throw"
        expect(errClient.fetchAvailableModels().isNotEmpty()).toBe(true)

        // Pre-aborted signal returns immediately & customStreamHandler intercepts
        val preAborted = KNodeAbortController().also { it.abort() }
        val abortedEvs = mutableListOf<AiStreamEvent>()
        errClient.streamChatCompletion(listOf(AiChatMessage("user", "hi")), AiReasoningMode.NONE, onEvent = { abortedEvs.add(it) }, signal = preAborted.signal)
        expect(abortedEvs.isEmpty()).toBe(true)

        LmStudioAiClient.customStreamHandler = { _, _, onEvent, _ ->
            onEvent(AiStreamEvent.Delta(content = "custom-intercept"))
            onEvent(AiStreamEvent.Done)
        }
        try {
            val customEvs = mutableListOf<AiStreamEvent>()
            errClient.streamChatCompletion(listOf(AiChatMessage("user", "hi")), AiReasoningMode.NONE, onEvent = { customEvs.add(it) })
            expect((customEvs.first() as AiStreamEvent.Delta).content).toBe("custom-intercept")
        } finally {
            LmStudioAiClient.customStreamHandler = null
        }

        // 2. ConfigManager updateConfig(Map) deep-merge + validation failure + PlainConfigSecretStore roundtrip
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
                "gemini" to mapOf(
                    "apiKey" to "gm-merged",
                    "oauthTokens" to mapOf("access_token" to "tok2", "refresh_token" to "ref2", "expiry_date" to 2_000_000_000_000L)
                ),
                "customPricing" to mapOf("mB" to mapOf("inputCostPer1M" to 0.5, "outputCostPer1M" to 1.5)),
                "lmStudioModelContextSizes" to mapOf("mB" to 16384),
                "customExtraStr" to "hello"
            )
        )
        expect(merged.openai.apiKey).toBe("sk-merged")
        expect(merged.gemini.oauthTokens?.accessToken).toBe("tok2")
        expect(merged.customPricing["mB"]?.inputCostPer1M).toBe(0.5)
        expect(merged.lmStudioModelContextSizes["mB"]).toBe(16384)
        expect(merged.extra["customExtraStr"]?.asString()).toBe("hello")

        expect.suspending {
            mgr.updateConfig(mapOf("lmStudioTarget" to mapOf("id" to "lms", "baseUrl" to "ftp://invalid")))
        }.rejects.toThrow(KNodeException::class)

        // 3. AiToolingSettingsSchema fromValueMap defaultModel sync across providers & resolveSyncModelOptions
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
