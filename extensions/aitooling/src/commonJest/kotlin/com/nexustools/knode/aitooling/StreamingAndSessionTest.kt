package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.ClaudeConfig
import com.nexustools.knode.aitooling.config.ConfigManager
import com.nexustools.knode.aitooling.config.GeminiConfig
import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.aitooling.parser.parsePartialJson
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiReasoningLevel
import com.nexustools.knode.aitooling.providers.AiReasoningMode
import com.nexustools.knode.aitooling.providers.AiStreamClientHostContext
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiToolCallDelta
import com.nexustools.knode.aitooling.providers.AiToolCallDeltaFunction
import com.nexustools.knode.aitooling.providers.LmStudioAiClient
import com.nexustools.knode.aitooling.providers.MultiProviderClientConfig
import com.nexustools.knode.aitooling.providers.SseLineReader
import com.nexustools.knode.aitooling.session.AiLiveChatSession
import com.nexustools.knode.aitooling.session.AiLiveChatSessionListener
import com.nexustools.knode.aitooling.tools.AbstractAiTool
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortController
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.http.KNodeHttp
import com.nexustools.knode.modules.stream.PassThrough
import kotlinx.coroutines.CompletableDeferred

private class HostCtx(var cfg: MultiProviderClientConfig) : AiStreamClientHostContext {
    override fun getClientConfig(): MultiProviderClientConfig = cfg
}

private class SnapshotTool : AbstractAiTool<Unit>() {
    override val name: String = "render_preview"
    override val category: AiToolCategory = AiToolCategory.CANVAS
    override val icon: String = "🖼️"
    override val description: String = "Render preview snapshot"
    override val parameters: OpenAiToolFunctionParameters = OpenAiToolFunctionParameters(
        properties = mapOf("label" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))))
    )

    override fun getLiveStatusLabel(partialArgs: BinaryValue, rawArgsStr: String): String =
        "Rendering ${partialArgs["label"]?.asString() ?: "..."}"

    override fun getCompletedStatusLabel(args: BinaryValue, result: Any?): String =
        "Rendered ${args["label"]?.asString() ?: "canvas"}"

    override suspend fun execute(context: Unit, args: BinaryValue): Any = mapOf(
        "status" to "ok",
        "previewBase64" to "AAAA_FAKE_PNG_DATA"
    )
}

@JestSuite("StreamingAndSession")
val streamingAndSessionSuite: JestSuiteNode = jestSuite("StreamingAndSessionTest") {

    afterEach {
        LmStudioAiClient.customStreamHandler = null
        LmStudioAiClient.lastRequestPayload = null
        LmStudioAiClient.lastRequestUrl = null
    }

    it("SseLineReader decodes UTF-8 split across chunks, CRLF, and honors KNodeAbortSignal", timeoutMs = 10_000L) {
        val stream = PassThrough()
        val utf8Line = "data: {\"delta\":\"Hi 🧠\"}\r\n"
        val bytes = utf8Line.encodeToByteArray()
        val split = bytes.indexOf("🧠".encodeToByteArray()[0]) + 2
        stream.write(KNodeBuffer.wrap(bytes.copyOfRange(0, split)))
        stream.write(KNodeBuffer.wrap(bytes.copyOfRange(split, bytes.size)))
        stream.write(KNodeBuffer.from("data: [DONE]"))
        stream.end()

        val lines = mutableListOf<String>()
        SseLineReader.streamLines(ScriptedFetchResponse(200, body = stream)) { line ->
            lines.add(line)
            true
        }
        expect(lines).toEqual(listOf("""data: {"delta":"Hi 🧠"}""", "data: [DONE]"))

        val abortCtrl = KNodeAbortController()
        val abortStream = PassThrough()
        abortStream.write(KNodeBuffer.from("data: first\n"))
        val seen = mutableListOf<String>()
        SseLineReader.streamLines(ScriptedFetchResponse(200, body = abortStream), abortCtrl.signal) { line ->
            seen.add(line)
            abortCtrl.abort()
            true
        }
        expect(seen).toEqual(listOf("data: first"))
    }

    it("LmStudioAiClient normalizes Claude and Gemini SSE streams and fails fast on malformed SSE lines and HTTP errors") {
        // Claude wire + SSE normalization
        val claudeFetch = ScriptedFetchModule { url, init ->
            expect(url).toBe("https://api.anthropic.com/v1/messages")
            expect(init.headers["x-api-key"]).toBe("ant-k")
            expect(init.headers["anthropic-version"]).toBe("2023-06-01")
            if (PlatformAiTooling.isBrowserEnvironment()) {
                expect(init.headers["anthropic-dangerous-direct-browser-access"]).toBe("true")
            }
            val body = listOf(
                """data: {"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"Plan."}}""",
                """data: {"type":"content_block_start","content_block":{"type":"tool_use","id":"tu_1","name":"lookup"}}""",
                """data: {"type":"content_block_delta","delta":{"type":"input_json_delta","partial_json":"{\"q\":\"x\"}"}}""",
                """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Done."}}""",
                ""
            ).joinToString("\n")
            ScriptedFetchResponse(200, textPayload = body)
        }
        val claudeClient = LmStudioAiClient(
            HostCtx(MultiProviderClientConfig(activeProvider = "claude", claudeApiKey = "ant-k", claudeModel = "claude-sonnet-5")),
            fetchModule = claudeFetch
        )
        val claudeEvents = mutableListOf<AiStreamEvent>()
        claudeClient.streamChatCompletion(
            listOf(AiChatMessage("user", "Hi")),
            AiReasoningMode.LOW,
            onEvent = { claudeEvents.add(it) }
        )
        expect(claudeEvents.any { it is AiStreamEvent.Delta && it.reasoningContent == "Plan." }).toBe(true)
        expect(claudeEvents.any { it is AiStreamEvent.Delta && it.toolCalls.firstOrNull()?.function?.name == "lookup" }).toBe(true)
        expect(claudeEvents.any { it is AiStreamEvent.Delta && it.content == "Done." }).toBe(true)
        expect(claudeEvents.last()).toBe(AiStreamEvent.Done)

        // Gemini wire + SSE normalization
        val geminiFetch = ScriptedFetchModule { url, _ ->
            expect(url.contains("gemini-2.5-flash:streamGenerateContent?alt=sse&key=gem-k")).toBe(true)
            val body = listOf(
                """data: {"candidates":[{"content":{"parts":[{"text":"Think","thought":true},{"text":"Reply"},{"functionCall":{"name":"paint","args":{"color":"blue"}}}]}}]}""",
                ""
            ).joinToString("\n")
            ScriptedFetchResponse(200, textPayload = body)
        }
        val geminiClient = LmStudioAiClient(
            HostCtx(MultiProviderClientConfig(activeProvider = "gemini", geminiApiKey = "gem-k", geminiModel = "gemini-2.5-flash")),
            fetchModule = geminiFetch
        )
        val geminiEvents = mutableListOf<AiStreamEvent>()
        geminiClient.streamChatCompletion(
            listOf(AiChatMessage("user", "Paint")),
            AiReasoningMode.NONE,
            onEvent = { geminiEvents.add(it) }
        )
        expect(geminiEvents.any { it is AiStreamEvent.Delta && it.reasoningContent == "Think" }).toBe(true)
        expect(geminiEvents.any { it is AiStreamEvent.Delta && it.content == "Reply" }).toBe(true)
        expect(geminiEvents.any { it is AiStreamEvent.Delta && it.toolCalls.firstOrNull()?.function?.name == "paint" }).toBe(true)

        // Malformed complete SSE line emits AiStreamEvent.Error
        val malformedFetch = ScriptedFetchModule { _, _ ->
            ScriptedFetchResponse(200, textPayload = "data: {bad-json\n")
        }
        val malformedClient = LmStudioAiClient(
            HostCtx(MultiProviderClientConfig(activeProvider = "lmstudio", lmStudioUrl = "http://localhost:1234")),
            fetchModule = malformedFetch
        )
        val malformedEvents = mutableListOf<AiStreamEvent>()
        malformedClient.streamChatCompletion(listOf(AiChatMessage("user", "Hi")), AiReasoningMode.NONE, onEvent = { malformedEvents.add(it) })
        expect(malformedEvents.any { it is AiStreamEvent.Error && it.message.contains("Malformed SSE JSON") }).toBe(true)

        // HTTP error emits AiStreamEvent.Error
        val errFetch = ScriptedFetchModule { _, _ -> ScriptedFetchResponse(401, textPayload = "bad key") }
        val errClient = LmStudioAiClient(
            HostCtx(MultiProviderClientConfig(activeProvider = "openai", openaiApiKey = "bad")),
            fetchModule = errFetch
        )
        val errEvents = mutableListOf<AiStreamEvent>()
        errClient.streamChatCompletion(listOf(AiChatMessage("user", "Hi")), AiReasoningMode.NONE, onEvent = { errEvents.add(it) })
        expect(errEvents.any { it is AiStreamEvent.Error && it.message.contains("HTTP 401") }).toBe(true)
    }

    it("LmStudioAiClient streams real SSE tool/reasoning/content deltas and models over local KNode.http server", timeoutMs = 20_000L) {
        ensureAiToolingTestPlatformInstalled()
        if (PlatformAiTooling.isBrowserEnvironment()) {
            return@it
        }

        val (events, models, errEvents) = runOnDefaultLoop {
            val server = KNodeHttp.createServer { req, res ->
                val chunks = mutableListOf<String>()
                req.onData { buf -> chunks.add(buf.toString()) }
                req.onEnd {
                    when (req.url) {
                        "/v1/chat/completions" -> {
                            val body = listOf(
                                """data: {"choices":[{"delta":{"reasoning_content":"Thinking..."}}]}""",
                                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"render_preview","arguments":"{\"label\":"}}]}}]}""",
                                """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"hero\"}"}}]}}]}""",
                                """data: {"choices":[{"delta":{"content":"All set!"}}]}""",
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
                            val payload = """{"data":[{"id":"qwen-local"},{"id":"llama-local"}]}"""
                            val bytes = payload.encodeToByteArray()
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
                            val bytes = "missing".encodeToByteArray()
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
                val client = LmStudioAiClient(
                    HostCtx(
                        MultiProviderClientConfig(
                            activeProvider = "lmstudio",
                            lmStudioUrl = "http://127.0.0.1:$port",
                            aiModel = "qwen-local"
                        )
                    )
                )
                val collected = mutableListOf<AiStreamEvent>()
                client.streamChatCompletion(listOf(AiChatMessage("user", "Render")), AiReasoningMode.MEDIUM, onEvent = { collected.add(it) })
                val discovered = client.fetchAvailableModels()

                val errClient = LmStudioAiClient(
                    HostCtx(MultiProviderClientConfig(activeProvider = "lmstudio")),
                    urlOverrideGetter = { "http://127.0.0.1:$port/bad" }
                )
                val errCollected = mutableListOf<AiStreamEvent>()
                errClient.streamChatCompletion(listOf(AiChatMessage("user", "Ping")), AiReasoningMode.NONE, onEvent = { errCollected.add(it) })

                Triple(collected, discovered, errCollected)
            } finally {
                server.close().await()
            }
        }

        expect(events.any { it is AiStreamEvent.Delta && it.reasoningContent == "Thinking..." }).toBe(true)
        expect(events.any { it is AiStreamEvent.Delta && it.content == "All set!" }).toBe(true)
        expect(events.any { it is AiStreamEvent.Delta && it.toolCalls.isNotEmpty() }).toBe(true)
        expect(events.last()).toBe(AiStreamEvent.Done)
        expect(models).toEqual(listOf("qwen-local", "llama-local"))
        expect(errEvents.any { it is AiStreamEvent.Error && it.message.contains("HTTP 404") }).toBe(true)
    }

    it("AiLiveChatSession runs multi-turn tool loop, omits previewBase64 from LLM messages, and tracks listener events") {
        val registry = ContextualToolRegistry(listOf(SnapshotTool()))
        val host = HostCtx(MultiProviderClientConfig(activeProvider = "openai", openaiApiKey = "k", openaiModel = "gpt-4o"))
        val client = LmStudioAiClient(host, toolsSchemaGetter = { registry.getOpenAiToolsSchema() })

        var turn = 0
        LmStudioAiClient.customStreamHandler = { payload, _, onEvent, _ ->
            turn++
            if (turn == 1) {
                onEvent(AiStreamEvent.Delta(reasoningContent = "Need preview."))
                onEvent(
                    AiStreamEvent.Delta(
                        toolCalls = listOf(
                            AiToolCallDelta(
                                index = 0,
                                id = "call_snap",
                                function = AiToolCallDeltaFunction(name = "render_preview", arguments = """{"label":"hero"}""")
                            )
                        )
                    )
                )
                onEvent(AiStreamEvent.Done)
            } else {
                // Verify previewBase64 was stripped before sending tool output back to LLM
                val toolMsg = payload.messages.last { it.role == "tool" }
                expect(toolMsg.content?.contains("AAAA_FAKE_PNG_DATA")).toBe(false)
                expect(toolMsg.content?.contains("<omitted_base64_png_rendered_in_ui>")).toBe(true)
                onEvent(AiStreamEvent.Delta(content = "<think>Final check</think>Preview complete."))
                onEvent(AiStreamEvent.Done)
            }
        }

        val log = mutableListOf<String>()
        var capturedPreview: String? = null
        val session = AiLiveChatSession(
            state = Unit,
            aiClient = client,
            toolRegistry = registry,
            defaultReasoningLevel = AiReasoningLevel.MAX,
            listener = object : AiLiveChatSessionListener {
                override fun onUserMessage(text: String, reasoningMode: String) {
                    log.add("user:$reasoningMode:$text")
                }
                override fun onToolStarted(toolCallId: String, toolName: String) {
                    log.add("toolStart:$toolName")
                }
                override fun onToolCompleted(
                    toolCallId: String,
                    toolName: String,
                    args: BinaryValue,
                    result: Any?,
                    completedLabel: String,
                    previewBase64: String?
                ) {
                    capturedPreview = previewBase64
                    log.add("toolDone:$completedLabel")
                }
                override fun onAssistantTextUpdated(visibleReplyText: String, rawText: String) {
                    log.add("reply:$visibleReplyText")
                }
            }
        )

        expect(session.getConnectionBadgeText().contains("OpenAI (gpt-4o) • 1 Tools Ready")).toBe(true)
        session.sendMessage(AiReasoningMode.MEDIUM, "Show preview")

        expect(turn).toBe(2)
        expect(capturedPreview).toBe("AAAA_FAKE_PNG_DATA")
        expect(log.contains("user:medium:Show preview")).toBe(true)
        expect(log.contains("toolStart:render_preview")).toBe(true)
        expect(log.contains("toolDone:Rendered hero")).toBe(true)
        expect(log.contains("reply:Preview complete.")).toBe(true)
        expect(session.messages.size).toBe(4) // user, assistant(tool_calls), tool, assistant
        expect(session.isStreaming).toBe(false)

        session.clearConversation()
        expect(session.messages.isEmpty()).toBe(true)
    }
}
