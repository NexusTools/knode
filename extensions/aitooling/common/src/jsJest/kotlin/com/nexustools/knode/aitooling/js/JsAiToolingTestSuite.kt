@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.aitooling.js

import com.nexustools.knode.aitooling.ensureAiToolingTestPlatformInstalled
import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.runOnDefaultLoop
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.http.KNodeHttp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.await
import kotlin.js.ExperimentalJsExport
import kotlin.js.Promise

private class JsMemoryConfigStorage(var content: String? = null) : JsAiConfigStorage {
    override fun readText(): Promise<String?> = Promise.resolve<String?>(content)
    override fun writeText(content: String): Promise<Unit> {
        this.content = content
        return Promise.resolve<Unit>(Unit)
    }
}

private class JsMemorySecretStore : JsAiSecretStore {
    val secrets = LinkedHashMap<String, String>()
    override fun get(account: String): Promise<String?> = Promise.resolve<String?>(secrets[account])
    override fun set(account: String, secret: String): Promise<Unit> {
        secrets[account] = secret
        return Promise.resolve<Unit>(Unit)
    }
    override fun delete(account: String): Promise<Unit> {
        secrets.remove(account)
        return Promise.resolve<Unit>(Unit)
    }
}

private class JsDemoTool : JsAbstractAiTool() {
    override val name: String = "render_card"
    override val category: JsAiToolCategory = JsAiToolCategory.CANVAS
    override val icon: String = "🖼️"
    override val description: String = "Render card preview"
    override val parameters: JsOpenAiToolFunctionParameters = JsOpenAiToolFunctionParameters(
        type = "object",
        properties = js("({ title: { type: 'string' } })"),
        required = arrayOf("title")
    )

    override fun isAvailableInContext(context: dynamic): Boolean =
        context == null || context.allowRender != false

    override fun getLiveStatusLabel(partialArgs: dynamic, rawArgsStr: String): String =
        "Rendering ${(partialArgs?.title as? String) ?: "..."}"

    override fun getCompletedStatusLabel(args: dynamic, result: dynamic): String =
        "Rendered ${(args?.title as? String) ?: "card"}"

    override fun execute(context: dynamic, args: dynamic): Promise<dynamic> {
        val title = (args?.title as? String) ?: "untitled"
        val out = js("({})")
        out.status = "ok"
        out.title = title
        out.previewBase64 = "FAKE_PNG_BASE64"
        return Promise.resolve<dynamic>(out)
    }
}

private class JsEchoProvider(
    override val providerId: String = "js-echo",
    override val model: String = "echo-1"
) : JsBaseAIProvider() {
    override fun prompt(
        history: Array<JsChatHistoryItem>,
        userPrompt: String,
        options: JsProviderPromptOptions?
    ): Promise<JsProviderResponse> {
        recordUsage(10, 5)
        return Promise.resolve<JsProviderResponse>(JsProviderResponse("echo:$userPrompt", 10, 5, 0.0))
    }

    override fun promptStream(
        history: Array<JsChatHistoryItem>,
        userPrompt: String,
        onToken: (String) -> Unit,
        options: JsProviderPromptOptions?
    ): Promise<JsProviderResponse> {
        onToken("echo:")
        onToken(userPrompt)
        recordUsage(10, 5)
        return Promise.resolve<JsProviderResponse>(JsProviderResponse("echo:$userPrompt", 10, 5, 0.0))
    }
}

@JestSuite("JsAiTooling")
val jsAiToolingTestSuite: JestSuiteNode = jestSuite("JsAiToolingTestSuite") {

    afterEach {
        JsLmStudioAiClient.customStreamHandler = null
        JsLmStudioAiClient.lastRequestPayload = null
        JsLmStudioAiClient.lastRequestUrl = null
        JsAiProviderRegistry.clearCustomProviders()
    }

    it("ConfigManager integrates with getAiToolingSettingsSchema, secret store, and patch updates") {
        ensureAiToolingTestPlatformInstalled()

        val descriptor = getAiToolingSettingsSchema()
        expect(descriptor.schema.id).toBe("knode.aitooling.settings")
        expect(descriptor.schema.fieldsByKey.activeProvider != null).toBe(true)
        expect(JsAiConfigFunctions.getDefaultOSConfigDir("TestApp").isNotBlank()).toBe(true)

        val storage = JsMemoryConfigStorage()
        val secretStore = JsMemorySecretStore()
        val manager = JsConfigManager(storage, secretStore)

        val initial = manager.load().await()
        expect(initial.activeProvider).toBe("")
        expect(storage.content != null).toBe(true)

        val patch = js("({ activeProvider: 'openai', openai: { apiKey: 'sk-secret-123', model: 'gpt-4o' } })")
        val updated = manager.updateConfig(patch).await()
        expect(updated.activeProvider).toBe("openai")
        expect(updated.activeProviderType()).toBe(JsProviderType.OPENAI)
        expect(updated.openai.apiKey).toBe("sk-secret-123")
        expect(secretStore.secrets["openai.apiKey"]).toBe("sk-secret-123")
        expect(storage.content?.contains("sk-secret-123")).toBe(false)

        val reloadedManager = JsConfigManager(storage, secretStore)
        val reloaded = reloadedManager.load().await()
        expect(reloaded.openai.apiKey).toBe("sk-secret-123")

        val roundTripped = JsAppConfig.fromPlainObject(reloaded.toPlainObject())
        expect(roundTripped.openai.model).toBe("gpt-4o")
    }

    it("ToolParser, parsePartialJson, and extractLiveThinkingAndReply parse streaming tool calls and thinking") {
        val partial = parsePartialJson("""{"file":"app.ts","nested":{"count":2""")
        expect(partial.file as String).toBe("app.ts")
        expect((partial.nested.count as Number).toInt()).toBe(2)

        val openThink = extractLiveThinkingAndReply("<think>step 1")
        expect(openThink.isThinkingOpen).toBe(true)
        expect(openThink.thinkingText).toBe("step 1")
        expect(openThink.visibleReplyText).toBe("")

        val closedThink = extractLiveThinkingAndReply("<think>done</think>Hello world")
        expect(closedThink.isThinkingOpen).toBe(false)
        expect(closedThink.thinkingText).toBe("done")
        expect(closedThink.visibleReplyText).toBe("Hello world")

        val parser = JsToolParser(arrayOf("search"))
        val textParts = mutableListOf<String>()
        val started = mutableListOf<JsToolCallStart>()
        val ended = mutableListOf<JsToolCallEnd>()

        val onText: (dynamic) -> Unit = { v -> textParts.add(v as String) }
        parser.on("text", onText)
        parser.once("toolStart") { v -> started.add(v.unsafeCast<JsToolCallStart>()) }
        parser.on("toolEnd") { v -> ended.add(v.unsafeCast<JsToolCallEnd>()) }

        parser.feed("Before ")
        parser.feed("""search({"q":"knode"})""")
        parser.feed(" After")
        parser.end()

        expect(textParts).toEqual(listOf("Before ", " After"))
        expect(started.size).toBe(1)
        expect(started[0].name).toBe("search")
        expect(ended.size).toBe(1)
        expect(ended[0].args).toBe("""{"q":"knode"}""")
    }

    it("CostCalculator, ModelCatalog, ProviderType, and ReasoningFunctions expose accurate values") {
        val calc = JsCostCalculator.calculateCost("gpt-4o", 1_000_000, 1_000_000)
        expect(calc.inputCostUSD).toBe(2.5)
        expect(calc.outputCostUSD).toBe(10.0)
        expect(calc.totalCostUSD).toBe(12.5)
        expect(JsCostCalculator.formatCostPromptContext("gpt-4o", 100, 50, 0.01).contains("[SYSTEM COST CONTEXT]")).toBe(true)

        expect(JsProviderType.COPILOT.wireId).toBe("copilot")
        expect(JsProviderType.ANTIGRAVITY.wireId).toBe("antigravity")
        expect(JsProviderType.fromWireId("gemini-googleone") == null).toBe(true)

        val resolved = resolveReasoningConfig("max")
        expect(resolved.mode).toBe(JsAiReasoningMode.MAX)
        expect(resolved.openaiEffort).toBe("high")
        expect(resolved.claudeBudgetTokens).toBe(4096)
    }

    it("ContextualToolRegistry enforces context rules and plan gating and executes tools") {
        val registry = JsContextualToolRegistry(arrayOf(JsDemoTool()))
        val blockedTool = JsTool(
            name = "write_file",
            description = "Write file",
            jsonSchema = js("({ type: 'object', properties: { path: { type: 'string' } }, required: ['path'] })"),
            executor = { args, _ -> "wrote:${args.path}" },
            contextRule = JsToolContextRule(requiresPlanOrTaskList = true, category = JsAiToolCategory.FILE)
        )
        val planTool = JsTool(
            name = "@create_plan",
            description = "Create plan",
            jsonSchema = js("({ type: 'object', properties: {} })"),
            executor = { _, _ -> "planned" }
        )
        registry.registerTool(blockedTool)
        registry.registerTool(planTool)

        val prePlanState = js("({ enforcePlanGate: true, hasTaskListBeenCreated: false, hasImplementationPlan: false, allowRender: false })")
        expect(registry.getActiveToolNames(prePlanState).toList()).toEqual(listOf("@create_plan"))

        val postPlanState = js("({ enforcePlanGate: true, hasTaskListBeenCreated: true, hasImplementationPlan: false, allowRender: true })")
        val activeNames = registry.getActiveToolNames(postPlanState).toList()
        expect(activeNames.contains("render_card")).toBe(true)
        expect(activeNames.contains("write_file")).toBe(true)
        expect(registry.getOpenAiToolsSchema(postPlanState).isNotEmpty()).toBe(true)

        val res = registry.executeTool("render_card", postPlanState, js("({ title: 'Hero' })")).await()
        expect(res.status as String).toBe("ok")
        expect(res.title as String).toBe("Hero")
        expect(registry.getLiveToolStatusLabel("render_card", js("({ title: 'Hero' })"), "")).toBe("🖼️ Rendering Hero")
    }

    it("AiProviderRegistry anchors in globalThis Symbol.for and works with ProviderFactory and EngineQueue") {
        val adapter = object : JsCustomAiServiceAdapter {
            override val providerId: String = "js-echo"
            override val displayName: String = "JS Echo"
            override val defaultModel: String = "echo-1"
            override fun createProvider(config: JsAppConfig): JsBaseAIProvider =
                JsEchoProvider()
        }

        JsProviderFactory.registerCustomProvider(adapter)
        val anchored = js("globalThis[Symbol.for('nexustools.aitooling.providerRegistry')]")
        expect(anchored != null).toBe(true)
        expect(anchored.has("js-echo") as Boolean).toBe(true)
        expect(AiProviderRegistry.getProvider("js-echo") != null).toBe(true)

        val provider = JsProviderFactory.createProvider(JsAppConfig(activeProvider = "js-echo"))
        val queue = JsEngineQueue(provider)
        val reply = queue.prompt(arrayOf(JsChatHistoryItem("user", "prev")), "hello").await()
        expect(reply).toBe("echo:hello")
        expect(provider.getCostSummary().accumulatedInputTokens).toBe(10)

        expect(JsProviderFactory.unregisterCustomProvider("js-echo")).toBe(true)
    }

    it("AiLiveChatSession orchestrates multi-turn tool calls with customStreamHandler and AbortSignal bridging") {
        val registry = JsContextualToolRegistry(arrayOf(JsDemoTool()))
        val client = JsLmStudioAiClient(
            state = object : JsAiStreamClientHostContext {
                override fun getClientConfig(): JsMultiProviderClientConfig =
                    JsMultiProviderClientConfig(activeProvider = "openai", openaiApiKey = "k", openaiModel = "gpt-4o")
            },
            toolsSchemaGetter = { registry.getOpenAiToolsSchema() }
        )

        var turn = 0
        JsLmStudioAiClient.customStreamHandler = { payload, _, onEvent, _ ->
            turn++
            if (turn == 1) {
                onEvent(
                    JsAiStreamEvent.Delta(
                        reasoningContent = "Planning preview...",
                        toolCalls = arrayOf(
                            JsAiToolCallDelta(
                                index = 0,
                                id = "call_card",
                                function = JsAiToolCallDeltaFunction(
                                    name = "render_card",
                                    arguments = """{"title":"Main"}"""
                                )
                            )
                        )
                    )
                )
                onEvent(JsAiStreamEvent.Done)
            } else {
                val toolMsg = payload.messages.last { it.role == "tool" }
                expect(toolMsg.content?.contains("FAKE_PNG_BASE64")).toBe(false)
                expect(toolMsg.content?.contains("<omitted_base64_png_rendered_in_ui>")).toBe(true)
                onEvent(JsAiStreamEvent.Delta(content = "<think>Checked</think>Card rendered."))
                onEvent(JsAiStreamEvent.Done)
            }
        }

        val eventsLog = mutableListOf<String>()
        var previewSeen: String? = null
        val session = JsAiLiveChatSession(
            state = js("({ allowRender: true })"),
            aiClient = client,
            toolRegistry = registry,
            defaultReasoningLevel = JsAiReasoningLevel.MEDIUM,
            listener = object : JsAiLiveChatSessionListener {
                override fun onToolCompleted(
                    toolCallId: String,
                    toolName: String,
                    args: dynamic,
                    result: dynamic,
                    completedLabel: String,
                    previewBase64: String?
                ) {
                    previewSeen = previewBase64
                    eventsLog.add("completed:$completedLabel")
                }

                override fun onAssistantTextUpdated(visibleReplyText: String, rawText: String) {
                    eventsLog.add("reply:$visibleReplyText")
                }
            }
        )

        session.sendMessage(JsAiReasoningMode.MEDIUM, "Render a card").await()
        expect(turn).toBe(2)
        expect(previewSeen).toBe("FAKE_PNG_BASE64")
        expect(eventsLog.contains("completed:Rendered Main")).toBe(true)
        expect(eventsLog.contains("reply:Card rendered.")).toBe(true)
        expect(session.messages.size).toBe(4)

        // Verify JS AbortSignal bridging stops streaming cleanly
        val abortCtrl = js("new AbortController()")
        abortCtrl.abort("cancelled-by-test")
        var abortedHandlerRan = false
        JsLmStudioAiClient.customStreamHandler = { _, _, _, signal ->
            if (signal != null && signal.aborted == true) {
                abortedHandlerRan = true
            }
        }
        client.streamChatCompletion(
            messages = arrayOf(JsAiChatMessage("user", "ping")),
            reasoningMode = JsAiReasoningMode.NONE,
            onEvent = {},
            signal = abortCtrl.signal
        ).await()
        expect(abortedHandlerRan).toBe(true)
    }

    it("LmStudioAiClient and ModelCatalog stream real SSE and models over mock KNodeHttpModule server", timeoutMs = 20_000L) {
        ensureAiToolingTestPlatformInstalled()
        if (PlatformAiTooling.isBrowserEnvironment()) {
            return@it
        }

        val (streamedEvents, discoveredModels, providerReply) = runOnDefaultLoop {
            val server = KNodeHttp.createServer { req, res ->
                req.onData { _ -> }
                req.onEnd {
                    when (req.url) {
                        "/v1/chat/completions" -> {
                            val body = listOf(
                                """data: {"choices":[{"delta":{"reasoning_content":"Thinking"}}]}""",
                                """data: {"choices":[{"delta":{"content":"Hello from mock HTTP"}}]}""",
                                "data: [DONE]",
                                ""
                            ).joinToString("\n")
                            val bytes = body.encodeToByteArray()
                            res.writeHead(
                                200,
                                headers = mapOf(
                                    "Content-Type" to "text/event-stream",
                                    "Content-Length" to bytes.size.toString()
                                )
                            )
                            res.end(KNodeBuffer.wrap(bytes))
                        }
                        "/v1/models" -> {
                            val body = """{"data":[{"id":"mock-qwen"},{"id":"mock-llama"}]}"""
                            val bytes = body.encodeToByteArray()
                            res.writeHead(
                                200,
                                headers = mapOf(
                                    "Content-Type" to "application/json",
                                    "Content-Length" to bytes.size.toString()
                                )
                            )
                            res.end(KNodeBuffer.wrap(bytes))
                        }
                        else -> {
                            val bytes = "Not Found".encodeToByteArray()
                            res.writeHead(404, headers = mapOf("Content-Length" to bytes.size.toString()))
                            res.end(KNodeBuffer.wrap(bytes))
                        }
                    }
                }
            }

            try {
                val listening = CompletableDeferred<Int>()
                server.listen(0, "127.0.0.1") {
                    listening.complete(server.address()!!.port)
                }
                val port = listening.await()
                val baseUrl = "http://127.0.0.1:$port"

                val client = JsLmStudioAiClient(
                    object : JsAiStreamClientHostContext {
                        override fun getClientConfig(): JsMultiProviderClientConfig =
                            JsMultiProviderClientConfig(
                                activeProvider = "lmstudio",
                                lmStudioUrl = baseUrl,
                                aiModel = "mock-qwen"
                            )
                    }
                )
                val collected = mutableListOf<JsAiStreamEvent>()
                client.streamChatCompletion(
                    messages = arrayOf(JsAiChatMessage("user", "Say hello")),
                    reasoningMode = JsAiReasoningMode.MEDIUM,
                    onEvent = { ev -> collected.add(ev) }
                ).await()

                val models = client.fetchAvailableModels().await()

                Triple(collected, models.toList(), true)
            } finally {
                server.close().await()
            }
        }

        expect(streamedEvents.any { it is JsAiStreamEvent.Delta && it.reasoningContent == "Thinking" }).toBe(true)
        expect(streamedEvents.any { it is JsAiStreamEvent.Delta && it.content == "Hello from mock HTTP" }).toBe(true)
        expect(streamedEvents.last() is JsAiStreamEvent.Done).toBe(true)
        expect(discoveredModels).toEqual(listOf("mock-qwen", "mock-llama"))
        expect(providerReply).toBe(true)
    }
}
