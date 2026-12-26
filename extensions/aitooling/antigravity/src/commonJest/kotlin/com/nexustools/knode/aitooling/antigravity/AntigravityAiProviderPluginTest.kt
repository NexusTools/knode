package com.nexustools.knode.aitooling.antigravity

import com.nexustools.knode.aitooling.catalog.ModelCatalog
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.api.KNodeChildProcess
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.api.KNodeFetchHeaders
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.api.KNodeFetchResponse
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.model.KNodeExecResult
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.model.KNodeSpawnOptions
import com.nexustools.knode.model.KNodeSpawnSyncResult
import com.nexustools.knode.modules.fetch.FetchHeaders
import com.nexustools.knode.promise.KNodePromise

private class AgyTestFetch(
    private val handler: (String, KNodeFetchRequestInit) -> KNodeFetchResponse
) : KNodeFetchModule {
    override fun fetch(url: String, init: KNodeFetchRequestInit): KNodePromise<KNodeFetchResponse> =
        KNodePromise.resolve(handler(url, init))
    override fun createHeaders(init: Map<String, String>): KNodeFetchHeaders = FetchHeaders(init)
}

private class AgyTestResponse(
    override val status: Int,
    private val textPayload: String = "",
    override val body: KNodeReadable? = null
) : KNodeFetchResponse {
    override val ok: Boolean get() = status in 200..299
    override val statusText: String get() = if (ok) "OK" else "Error"
    override val url: String get() = "http://127.0.0.1:41999"
    override val redirected: Boolean get() = false
    override val headers: KNodeFetchHeaders = FetchHeaders()
    override var bodyUsed: Boolean = false
    override fun arrayBuffer(): KNodePromise<KNodeBuffer> = bytes()
    override fun bytes(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.from(textPayload))
    override fun text(): KNodePromise<String> = KNodePromise.resolve(textPayload)
    override fun clone(): KNodeFetchResponse = AgyTestResponse(status, textPayload, body)
}

private object NoopDisposable : KNodeDisposable {
    override fun dispose() {}
}

private class FakeReadable(private val chunks: List<String>) : KNodeReadable {
    private val dataListeners = ArrayList<(KNodeBuffer) -> Unit>()
    private val endListeners = ArrayList<() -> Unit>()
    override val isReadable: Boolean = true
    override var isEnded: Boolean = false
    override var isPaused: Boolean = true
    override val bytesRead: Long = 0L
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false

    override fun read(maxBytes: Int): KNodePromise<KNodeBuffer?> = KNodePromise.resolve(null)
    override fun readAll(): KNodePromise<KNodeBuffer> = KNodePromise.resolve(KNodeBuffer.from(chunks.joinToString("")))
    override fun pause(): KNodeReadable {
        isPaused = true
        return this
    }
    override fun resume(): KNodeReadable {
        isPaused = false
        for (c in chunks) {
            val buf = KNodeBuffer.from(c)
            for (l in dataListeners) l(buf)
        }
        isEnded = true
        for (l in endListeners) l()
        return this
    }
    override fun unshift(buffer: KNodeBuffer) {}
    override fun pipe(destination: KNodeWritable, endDestination: Boolean): KNodePromise<Long> =
        KNodePromise.resolve(0L)
    override fun onData(listener: (KNodeBuffer) -> Unit): KNodeDisposable {
        dataListeners += listener
        return NoopDisposable
    }
    override fun onEnd(listener: () -> Unit): KNodeDisposable {
        endListeners += listener
        return NoopDisposable
    }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = NoopDisposable
    override fun onClose(listener: () -> Unit): KNodeDisposable = NoopDisposable
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

private class FakeWritable(val written: StringBuilder = StringBuilder()) : KNodeWritable {
    override val isWritable: Boolean = true
    override var isFinished: Boolean = false
    override val bytesWritten: Long get() = written.length.toLong()
    override var highWaterMark: Int = 16384
    override var byteOrder: KNodeByteOrder = KNodeByteOrder.LITTLE_ENDIAN
    override val isDisposed: Boolean = false

    override fun write(buffer: KNodeBuffer): Boolean {
        written.append(buffer.toString())
        return true
    }
    override fun flush(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun end(finalBuffer: KNodeBuffer?): KNodePromise<Unit> {
        if (finalBuffer != null) written.append(finalBuffer.toString())
        isFinished = true
        return KNodePromise.resolve(Unit)
    }
    override fun onDrain(listener: () -> Unit): KNodeDisposable = NoopDisposable
    override fun onFinish(listener: () -> Unit): KNodeDisposable = NoopDisposable
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = NoopDisposable
    override fun onClose(listener: () -> Unit): KNodeDisposable = NoopDisposable
    override fun close(): KNodePromise<Unit> = KNodePromise.resolve(Unit)
    override fun dispose() {}
}

private class FakeChildProcess(
    stdoutChunks: List<String>,
    private val exitCodeValue: Int = 0
) : KNodeChildProcess {
    private val fakeStdout = FakeReadable(stdoutChunks)
    private val fakeStderr = FakeReadable(emptyList())
    val fakeStdin = FakeWritable()
    private val closeListeners = ArrayList<(Int?, String?) -> Unit>()

    override val pid: Int = 4242
    override val stdin: KNodeWritable = fakeStdin
    override val stdout: KNodeReadable = fakeStdout
    override val stderr: KNodeReadable = fakeStderr
    override var killed: Boolean = false
    override val exitCode: Int get() = exitCodeValue
    override val signalCode: String? = null
    override val connected: Boolean = false

    override fun kill(signal: String): Boolean {
        killed = true
        return true
    }
    override fun send(message: Any?): Boolean = false
    override fun disconnect() {}
    override fun ref(): KNodeChildProcess = this
    override fun unref(): KNodeChildProcess = this
    override fun onSpawn(listener: () -> Unit): KNodeDisposable {
        listener()
        return NoopDisposable
    }
    override fun onExit(listener: (Int?, String?) -> Unit): KNodeDisposable = NoopDisposable
    override fun onClose(listener: (Int?, String?) -> Unit): KNodeDisposable {
        closeListeners += listener
        listener(exitCodeValue, null)
        return NoopDisposable
    }
    override fun onError(listener: (Throwable) -> Unit): KNodeDisposable = NoopDisposable
    override fun onMessage(listener: (Any?) -> Unit): KNodeDisposable = NoopDisposable
    override fun onDisconnect(listener: () -> Unit): KNodeDisposable = NoopDisposable
    override val isDisposed: Boolean = false
    override fun dispose() {}
}

private class FakeChildProcessModule(
    private val execHandler: (String, List<String>) -> KNodeExecResult,
    private val spawnHandler: (String, List<String>) -> FakeChildProcess
) : KNodeChildProcessModule {
    override fun spawn(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        spawnHandler(command, args)
    override fun exec(command: String, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
        KNodePromise.resolve(execHandler(command, emptyList()))
    override fun execFile(file: String, args: List<String>, options: KNodeExecOptions): KNodePromise<KNodeExecResult> =
        KNodePromise.resolve(execHandler(file, args))
    override fun spawnSync(command: String, args: List<String>, options: KNodeSpawnOptions): KNodeSpawnSyncResult =
        throw UnsupportedOperationException()
    override fun execSync(command: String, options: KNodeExecOptions): KNodeBuffer =
        throw UnsupportedOperationException()
    override fun execFileSync(file: String, args: List<String>, options: KNodeExecOptions): KNodeBuffer =
        throw UnsupportedOperationException()
    override fun fork(modulePath: String, args: List<String>, options: KNodeSpawnOptions): KNodeChildProcess =
        throw UnsupportedOperationException()
}

@JestSuite("AntigravityAiProviderPlugin")
val antigravityAiProviderPluginSuite: JestSuiteNode = jestSuite("AntigravityAiProviderPluginTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
        ModelCatalog.clearRegisteredModels()
    }

    it("registers all three sanctioned adapters and rejects unconfigured Connect access") {
        AntigravityAiProviderPlugin.register()
        AntigravityAiProviderPlugin.register()

        expect(AiProviderRegistry.getProvider("antigravity")).toBeNotNull()
        expect(AiProviderRegistry.getProvider("antigravity-cli")).toBeNotNull()
        expect(AiProviderRegistry.getProvider("antigravity-python")).toBeNotNull()

        val created = ProviderFactory.createProvider(
            AppConfig(
                activeProvider = "antigravity",
                extra = mapOf("antigravityModel" to BinaryValue.ofString("antigravity-claude-4-sonnet"))
            )
        )
        expect(created is AntigravityProvider).toBe(true)

        var errCode: String? = null
        try {
            AntigravityConversationServiceBridge().listConversations()
        } catch (err: KNodeException) {
            errCode = err.code
        }
        expect(errCode).toBe("ERR_ANTIGRAVITY_NOT_CONFIGURED")
    }

    it("supports Connect HTTP+JSON CRUD operations with Connect-Protocol-Version and CSRF header") {
        val seenUrls = ArrayList<String>()
        val fetch = AgyTestFetch { url, init ->
            seenUrls += url
            expect(init.headers["Connect-Protocol-Version"]).toBe("1")
            expect(init.headers["X-Codeium-Csrf-Token"]).toBe("csrf-secret")
            when {
                url.endsWith("/CreateConversation") -> AgyTestResponse(
                    200,
                    """{"conversation":{"conversationId":"conv-1","title":"Plan","model":"antigravity-gemini-3-pro"}}"""
                )
                url.endsWith("/ListConversations") -> AgyTestResponse(
                    200,
                    """{"conversations":[{"conversationId":"conv-1","title":"Plan"}]}"""
                )
                url.endsWith("/GetConversation") -> AgyTestResponse(
                    200,
                    """{"conversation":{"conversationId":"conv-1","title":"Plan","messages":[{"role":"user","content":"hi"}]}}"""
                )
                url.endsWith("/UpdateConversation") -> AgyTestResponse(
                    200,
                    """{"conversation":{"conversationId":"conv-1","title":"Updated"}}"""
                )
                url.endsWith("/DeleteConversation") -> AgyTestResponse(200, """{"deleted":true}""")
                else -> AgyTestResponse(
                    200,
                    """{"text":"Hello from Connect","usage":{"inputTokens":12,"outputTokens":8}}"""
                )
            }
        }

        val bridge = AntigravityConversationServiceBridge(
            address = "127.0.0.1:41999",
            csrfToken = "csrf-secret",
            fetchModule = fetch
        )
        val created = bridge.createConversation(title = "Plan", model = "antigravity-gemini-3-pro")
        expect(created.conversationId).toBe("conv-1")
        expect(bridge.listConversations().size).toBe(1)
        expect(bridge.getConversation("conv-1").messages.size).toBe(1)
        expect(bridge.updateConversation(created.copy(title = "Updated")).title).toBe("Updated")
        expect(bridge.deleteConversation("conv-1")).toBe(true)

        val msgRes = bridge.sendMessage("antigravity-gemini-3-pro", emptyList(), "ping", conversationId = "conv-1")
        expect(msgRes.text).toBe("Hello from Connect")
        expect(msgRes.inputTokens).toBe(12)
        expect(seenUrls.any { it.startsWith("http://127.0.0.1:41999/exa.language_server_pb.LanguageServerService/") }).toBe(true)
    }

    it("supports agy CLI and Python SDK subprocess bridges via child_process") {
        var lastSpawn: FakeChildProcess? = null
        val fakeCp = FakeChildProcessModule(
            execHandler = { file, _ ->
                if (file == "agy") {
                    KNodeExecResult(
                        stdout = KNodeBuffer.from("""{"text":"CLI reply","usage":{"inputTokens":3,"outputTokens":4}}"""),
                        stderr = KNodeBuffer.from("")
                    )
                } else {
                    KNodeExecResult(
                        stdout = KNodeBuffer.from("""{"text":"Python reply","usage":{"input_tokens":5,"output_tokens":6}}"""),
                        stderr = KNodeBuffer.from("")
                    )
                }
            },
            spawnHandler = { command, _ ->
                val chunks = if (command == "agy") {
                    listOf("""{"type":"delta","text":"CLI "}""" + "\n" + """{"type":"done"}""" + "\n")
                } else {
                    listOf("""{"type":"delta","text":"Python "}""" + "\n" + """{"type":"done"}""" + "\n")
                }
                FakeChildProcess(chunks).also { lastSpawn = it }
            }
        )

        val cli = AntigravityCliBridge(childProcess = fakeCp)
        expect(cli.prompt("antigravity-gemini-3-pro", listOf(ChatHistoryItem("user", "prev")), "go").text).toBe("CLI reply")
        val cliEvents = ArrayList<AiStreamEvent>()
        cli.streamChat("antigravity-gemini-3-pro", emptyList(), "stream", onEvent = { cliEvents += it })
        expect(cliEvents.any { it is AiStreamEvent.Delta && it.content == "CLI " }).toBe(true)

        val py = AntigravityPythonSdkBridge(childProcess = fakeCp)
        expect(py.prompt("antigravity-gemini-3-pro", emptyList(), "go").text).toBe("Python reply")
        val pyEvents = ArrayList<AiStreamEvent>()
        py.streamChat("antigravity-gemini-3-pro", listOf(AiChatMessage("user", "stream")), onEvent = { pyEvents += it })
        expect(pyEvents.any { it is AiStreamEvent.Delta && it.content == "Python " }).toBe(true)
        expect(lastSpawn?.fakeStdin?.written?.toString()?.contains("\"action\":\"chat\"")).toBe(true)
    }
}
