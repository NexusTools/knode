package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class MockDaemonIpcServiceImpl(
    var updateConfigOk: Boolean = true,
    var triggerActionOk: Boolean = true,
    var shutdownOk: Boolean = true,
    var lastActionPayload: BinaryValue = BinaryValue.Null
) : DaemonIpcService {
    override suspend fun health(): DaemonHealthSnapshot = DaemonHealthSnapshot(
        state = DaemonLifecycleState.RUNNING,
        healthy = true,
        pid = 123L,
        message = "ok"
    )

    override suspend fun metrics(): DaemonMetricsSnapshot = DaemonMetricsSnapshot(
        daemonId = "mock",
        state = DaemonLifecycleState.RUNNING,
        pid = 123L,
        customMetrics = mapOf("k" to "v")
    )

    override suspend fun logs(
        minimumLevel: DaemonLogLevel,
        searchQuery: String,
        limit: Int
    ): List<DaemonLogEntry> = emptyList()

    override suspend fun getConfig(): Map<String, Any?> = mapOf("a" to 1)

    override suspend fun updateConfig(values: Map<String, Any?>): Boolean = updateConfigOk

    override suspend fun triggerAction(actionId: String, payload: BinaryValue): Boolean {
        lastActionPayload = payload
        return triggerActionOk
    }

    override suspend fun shutdown(gracefulTimeoutMs: Long): Boolean = shutdownOk
}

@JestSuite
val daemonCoverageGapSuite: JestSuiteNode = jestSuite("DaemonCoverageGapTest") {

    it("covers DaemonLineSplitter, DaemonExitCodes, DaemonLogLevel, and UnsupportedDaemonIpcTransport") {
        val splitter = DaemonLineSplitter()
        expect(splitter.flushTail()).toBeNull()
        expect(splitter.appendAndExtractLines("first\r\nsecond\npartial")).toEqual(listOf("first", "second"))
        expect(splitter.appendAndExtractLines("")).toEqual(emptyList<String>())
        expect(splitter.flushTail()).toBe("partial")
        expect(splitter.flushTail()).toBeNull()

        expect(DaemonExitCodes.describe(DaemonExitCodes.OK)).toContain("OK")
        expect(DaemonExitCodes.describe(DaemonExitCodes.CONFIG_ERROR)).toContain("64")
        expect(DaemonExitCodes.describe(DaemonExitCodes.IPC_BIND_FAILED)).toContain("69")
        expect(DaemonExitCodes.describe(DaemonExitCodes.CRASH)).toContain("70")
        expect(DaemonExitCodes.describe(DaemonExitCodes.FATAL)).toContain("71")
        expect(DaemonExitCodes.describe(DaemonExitCodes.ALREADY_RUNNING)).toContain("75")
        expect(DaemonExitCodes.describe(99)).toContain("99")

        expect(DaemonLogLevel.fromLabel(null)).toBe(DaemonLogLevel.INFO)
        expect(DaemonLogLevel.fromLabel("debug")).toBe(DaemonLogLevel.DEBUG)
        expect(DaemonLogLevel.fromLabel("WARNING")).toBe(DaemonLogLevel.WARN)
        expect(DaemonLogLevel.fromLabel("ERR")).toBe(DaemonLogLevel.ERROR)
        expect(DaemonLogLevel.fromLabel("FATAL")).toBe(DaemonLogLevel.FATAL)
        expect(DaemonLogLevel.fromLabel("TRACE")).toBe(DaemonLogLevel.TRACE)

        val unsup = UnsupportedDaemonIpcTransport()
        var pubErr = false
        try {
            unsup.publishEvent(DaemonIpcEvent("ev"))
        } catch (_: DaemonUnsupportedException) {
            pubErr = true
        }
        expect(pubErr).toBe(true)
        var onEventErr = false
        try {
            unsup.onEvent { }
        } catch (_: DaemonUnsupportedException) {
            onEventErr = true
        }
        expect(onEventErr).toBe(true)
    }

    it("covers DaemonLogBuffer eviction, sequence assignment, filtering, tail, and text export") {
        val buf = DaemonLogBuffer(capacity = 2)
        val seen = mutableListOf<DaemonLogEntry>()
        val unsub = buf.onAppend { seen += it }

        val e1 = buf.append(level = DaemonLogLevel.DEBUG, source = "worker-a", message = "first msg", timestampMs = 10L)
        expect(e1.sequence).toEqual(1L)
        val e2 = buf.appendEntry(DaemonLogEntry(sequence = 5L, timestampMs = 20L, level = DaemonLogLevel.WARN, source = "worker-b", message = "second msg"))
        expect(e2.sequence).toEqual(5L)
        val e3 = buf.appendEntry(DaemonLogEntry(sequence = 0L, timestampMs = 30L, level = DaemonLogLevel.ERROR, source = "worker-c", message = "third msg"))
        expect(e3.sequence).toEqual(6L)
        expect(seen.size).toEqual(3)

        // Capacity = 2 evicted e1
        expect(buf.snapshot().map { it.sequence }).toEqual(listOf(5L, 6L))
        expect(buf.tail(0)).toEqual(emptyList<DaemonLogEntry>())
        expect(buf.tail(1).map { it.sequence }).toEqual(listOf(6L))
        expect(buf.filter(DaemonLogLevel.TRACE, "worker-b").size).toEqual(1)
        expect(buf.filter(DaemonLogLevel.TRACE, "ERROR").size).toEqual(1)
        expect(buf.exportText(DaemonLogLevel.WARN, "second")).toContain("second msg")

        unsub()
        buf.clear()
        expect(buf.snapshot()).toEqual(emptyList<DaemonLogEntry>())
    }

    it("covers DaemonIpcPendingRegistry and DaemonLaunchContract malformed inputs") {
        val reg = DaemonIpcPendingRegistry(KNodePlatformLock())
        val d1 = reg.registerPending(1L)
        reg.completePending(1L, DaemonIpcResponse.ok(1L))
        expect(d1.await().ok).toBe(true)
        reg.completePending(999L, DaemonIpcResponse.ok(999L))

        val d2 = reg.registerPending(2L)
        val d3 = reg.registerPending(3L)
        reg.removePending(2L)
        reg.failAllPending("closed")
        expect(d2.isCompleted).toBe(false)
        expect(d3.await().error).toBe("closed")

        fun expectInvalidContract(args: List<String>, env: Map<String, String> = emptyMap()) {
            var caught = false
            try {
                DaemonLaunchContract.parse(args = args, env = env)
            } catch (_: DaemonUnsupportedException) {
                caught = true
            }
            expect(caught).toBe(true)
        }

        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT))
        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT, "   "))
        expectInvalidContract(listOf("${DaemonLaunchContract.ARG_ENDPOINT}=   "))
        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT, "ep", DaemonLaunchContract.ARG_RUNTIME_DIR))
        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT, "ep", DaemonLaunchContract.ARG_RUNTIME_DIR, "  "))
        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT, "ep", "${DaemonLaunchContract.ARG_RUNTIME_DIR}= "))
        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT, "ep", DaemonLaunchContract.ARG_PARENT_PID))
        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT, "ep", DaemonLaunchContract.ARG_PARENT_PID, "abc"))
        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT, "ep", "${DaemonLaunchContract.ARG_PARENT_PID}=0"))
        expectInvalidContract(listOf(DaemonLaunchContract.ARG_ENDPOINT, "ep"), mapOf(DaemonLaunchContract.ENV_SUPERVISED to "maybe"))

        val falseSup = DaemonLaunchContract.parse(
            args = listOf(DaemonLaunchContract.ARG_ENDPOINT, "ep", "--unknown-flag"),
            env = mapOf(DaemonLaunchContract.ENV_SUPERVISED to "no")
        )
        expect(falseSup.supervised).toBe(false)
    }

    it("covers DaemonIpcBridge, InMemoryDaemonIpcTransport error/async branches, and snapshot decoders") {
        val mem = InMemoryDaemonIpcTransport()
        expect(mem.startServer("   ") { DaemonIpcResponse.ok(it.id) }).toBe(false)
        expect(mem.connectClient("   ")).toBe(false)
        expect(mem.connectClient("missing")).toBe(false)
        expect(mem.publishEvent(DaemonIpcEvent("x"))).toBe(false)
        expect(mem.sendRequest(DaemonIpcRequest(1L, DaemonIpcOp.PING)).ok).toBe(false)

        val service = MockDaemonIpcServiceImpl(updateConfigOk = false, triggerActionOk = false, shutdownOk = false)
        val bridge = DaemonIpcBridge(mem)
        expect(bridge.publishState(DaemonLifecycleState.STARTING)).toBe(false)
        expect(bridge.publishLog(DaemonLogEntry(1L, 0L, DaemonLogLevel.INFO, "s", "m"))).toBe(false)
        expect(bridge.publishHealth(DaemonHealthSnapshot(DaemonLifecycleState.RUNNING, true))).toBe(false)
        expect(bridge.publishMetrics(DaemonMetricsSnapshot("d", DaemonLifecycleState.RUNNING))).toBe(false)

        // Error responses when client is disconnected
        expect(bridge.ping().healthy).toBe(false)
        expect(bridge.getStatus().state).toBe(DaemonLifecycleState.DEGRADED)
        expect(bridge.getLogs()).toEqual(emptyList<DaemonLogEntry>())
        expect(bridge.getConfig()).toEqual(emptyMap<String, Any?>())
        expect(bridge.updateConfig(mapOf("a" to 2))).toBe(false)
        expect(bridge.triggerAction("nope")).toBe(false)
        expect(bridge.triggerActionPayload("nope", BinaryValue.ofInt(5))).toBe(false)
        expect(bridge.shutdown()).toBe(false)

        bridge.serve(service)
        bridge.registerHandler("boom") { throw IllegalStateException("handler-err") }
        bridge.unregisterHandler("boom")
        bridge.registerHandler("boom") { throw IllegalStateException("handler-err") }

        expect(bridge.startServerAsync("cov-bridge")).toBe(true)
        expect(bridge.connectClientAsync("cov-bridge")).toBe(true)
        expect(bridge.resolvedEndpoint).toBe("memory://cov-bridge")

        // Server rejects update/action/shutdown -> error responses map back to false
        expect(bridge.updateConfig(mapOf("a" to 2))).toBe(false)
        expect(bridge.triggerActionPayload("custom", BinaryValue.ofString("hi"))).toBe(false)
        expect(service.lastActionPayload.asString()).toBe("hi")
        expect(bridge.shutdown()).toBe(false)

        val errResp = bridge.requestRaw("boom")
        expect(errResp.ok).toBe(false)
        expect(errResp.error).toContain("handler-err")

        // publishState with previous state & publishMetrics
        val events = mutableListOf<DaemonIpcEvent>()
        val unsubEv = bridge.onEvent { events += it }
        expect(bridge.publishState(DaemonLifecycleState.RUNNING, reason = "ready", previous = DaemonLifecycleState.STARTING)).toBe(true)
        expect(bridge.publishHealth(DaemonHealthSnapshot(DaemonLifecycleState.RUNNING, true))).toBe(true)
        expect(bridge.publishMetrics(DaemonMetricsSnapshot("cov", DaemonLifecycleState.RUNNING, customMetrics = mapOf("m" to "1")))).toBe(true)
        expect(events.size).toEqual(3)
        unsubEv()

        // Default interface suspend wrappers
        val defaultAdapter = object : DaemonIpcTransport {
            override val isSupported: Boolean = true
            override val isServerRunning: Boolean = false
            override val isClientConnected: Boolean = false
            override val resolvedEndpoint: String? = null
            override fun startServer(endpointName: String, runtimeDir: String, onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse) = true
            override fun stopServer() {}
            override fun connectClient(endpointName: String, runtimeDir: String, timeoutMs: Int) = true
            override fun disconnectClient() {}
            override suspend fun sendRequest(request: DaemonIpcRequest, timeoutMs: Long) = DaemonIpcResponse.ok(request.id)
            override fun publishEvent(event: DaemonIpcEvent) = false
            override fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit = {}
        }
        expect(defaultAdapter.startServerAsync("x") { DaemonIpcResponse.ok(it.id) }).toBe(true)
        expect(defaultAdapter.connectClientAsync("x")).toBe(true)
        defaultAdapter.onResponseFlushed { _, _ -> }.invoke()

        // Fallback decoding for unknown state / missing fields
        val unknownHealth = DaemonIpcBridge.decodeHealthSnapshot(BinaryValue.ofObject(mapOf("state" to BinaryValue.ofString("BOGUS"))))
        expect(unknownHealth.state).toBe(DaemonLifecycleState.UNCONFIGURED)
        val unknownMetrics = DaemonIpcBridge.decodeMetricsSnapshot(BinaryValue.ofObject(mapOf("state" to BinaryValue.ofString("BOGUS"))))
        expect(unknownMetrics.state).toBe(DaemonLifecycleState.UNCONFIGURED)

        bridge.close()
    }

    it("covers DaemonHost validation, contract accessors, aliases, and static run overloads") {
        val service = MockDaemonIpcServiceImpl(shutdownOk = false)
        val host = DaemonHost(bridge = DaemonIpcBridge.createInMemory(), service = service)
        expect(host.contract).toBeNull()

        var blankErr = false
        try {
            host.start(DaemonLaunchContract(endpointName = "   "))
        } catch (_: DaemonUnsupportedException) {
            blankErr = true
        }
        expect(blankErr).toBe(true)

        expect(host.run(DaemonLaunchContract(endpointName = "   "))).toEqual(DaemonExitCodes.CONFIG_ERROR)
        expect(
            DaemonHost.run(
                args = listOf(DaemonLaunchContract.ARG_ENDPOINT, "   "),
                service = service,
                registerSignalHandlers = false
            )
        ).toEqual(DaemonExitCodes.CONFIG_ERROR)

        val validHost = DaemonHost(
            bridge = DaemonIpcBridge.createInMemory(),
            service = service,
            aliases = mapOf(DaemonIpcOp.SHUTDOWN to listOf(" ", "quit")),
            stderrWriter = { }
        )
        val code = validHost.run(
            contract = DaemonLaunchContract(endpointName = "alias-ep"),
            registerSignalHandlers = true
        ) { runningHost ->
            expect(runningHost.contract?.endpointName).toBe("alias-ep")
            expect(runningHost.isRunning).toBe(true)
            runningHost.appendLog(message = "started")
            runningHost.requestStop()
        }
        expect(code).toEqual(DaemonExitCodes.OK)
        validHost.stop()

        // InMemoryDaemonIpcTransport isClientConnected + throwing server handler branches
        val throwMem = InMemoryDaemonIpcTransport()
        expect(throwMem.isClientConnected).toBe(false)
        expect(
            throwMem.startServer("throw-mem") { req ->
                when (req.op) {
                    "null-msg" -> throw RuntimeException()
                    "cancel" -> throw CancellationException("cancelled-req")
                    else -> throw IllegalStateException("mem-boom")
                }
            }
        ).toBe(true)
        expect(throwMem.connectClient("throw-mem")).toBe(true)
        expect(throwMem.isClientConnected).toBe(true)
        val nullMsgResp = throwMem.sendRequest(DaemonIpcRequest(10L, "null-msg"))
        expect(nullMsgResp.ok).toBe(false)
        expect(nullMsgResp.error).toBe("RuntimeException")
        val boomResp = throwMem.sendRequest(DaemonIpcRequest(11L, "other"))
        expect(boomResp.ok).toBe(false)
        expect(boomResp.error).toBe("mem-boom")
        throwMem.disconnectClient()
        expect(throwMem.isClientConnected).toBe(false)
        throwMem.stopServer()

        // DaemonHost RPC forwarding via wrappedService + shutdown rejection (ok=false) + static run(contract, service, bridge)
        val channel = "host-cov-rpc"
        val sharedMemServer = InMemoryDaemonIpcTransport()
        val serverBridge = DaemonIpcBridge(sharedMemServer)
        val rpcService = MockDaemonIpcServiceImpl(updateConfigOk = true, triggerActionOk = true, shutdownOk = true)
        val clientBridge = DaemonIpcBridge(sharedMemServer)
        val stderrLines = mutableListOf<String>()

        coroutineScope {
            val hostJob = launch {
                val exit = DaemonHost.run(
                    args = listOf(DaemonLaunchContract.ARG_ENDPOINT, channel),
                    service = rpcService,
                    bridge = serverBridge,
                    registerSignalHandlers = false,
                    stderrWriter = { stderrLines += it }
                )
                expect(exit).toEqual(DaemonExitCodes.OK)
            }
            while (!sharedMemServer.isServerRunning) {
                delay(5)
            }
            expect(clientBridge.connectClient(channel)).toBe(true)
            expect(clientBridge.getStatus().daemonId).toBe("mock")
            expect(clientBridge.getConfig()["a"]).toEqual(1)
            expect(clientBridge.updateConfig(mapOf("k" to "v"))).toBe(true)
            expect(clientBridge.triggerAction("ping-act")).toBe(true)
            expect(clientBridge.shutdown()).toBe(true)
            hostJob.join()
        }
        clientBridge.close()
        serverBridge.close()

        // DaemonHost bind failure (startServer returns false & throws) logs diagnostics and returns IPC_BIND_FAILED
        val bindErrors = mutableListOf<String>()
        val failStartTransport = object : DaemonIpcTransport {
            override val isSupported: Boolean = true
            override val isServerRunning: Boolean = false
            override val isClientConnected: Boolean = false
            override val resolvedEndpoint: String? = null
            override fun startServer(endpointName: String, runtimeDir: String, onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse) = false
            override fun stopServer() {}
            override fun connectClient(endpointName: String, runtimeDir: String, timeoutMs: Int) = false
            override fun disconnectClient() {}
            override suspend fun sendRequest(request: DaemonIpcRequest, timeoutMs: Long) = DaemonIpcResponse.error(request.id, "na")
            override fun publishEvent(event: DaemonIpcEvent) = false
            override fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit = {}
        }
        val bindFailCode = DaemonHost(
            bridge = DaemonIpcBridge(failStartTransport),
            service = service,
            stderrWriter = { bindErrors += it }
        ).run(DaemonLaunchContract(endpointName = "bind-fail"), registerSignalHandlers = false)
        expect(bindFailCode).toEqual(DaemonExitCodes.IPC_BIND_FAILED)
        expect(bindErrors.any { it.contains("Failed to start daemon IPC server") }).toBe(true)

        val throwStartTransport = object : DaemonIpcTransport {
            override val isSupported: Boolean = true
            override val isServerRunning: Boolean = false
            override val isClientConnected: Boolean = false
            override val resolvedEndpoint: String? = null
            override fun startServer(endpointName: String, runtimeDir: String, onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse): Boolean {
                throw IllegalStateException("bind-boom")
            }
            override fun stopServer() {}
            override fun connectClient(endpointName: String, runtimeDir: String, timeoutMs: Int) = false
            override fun disconnectClient() {}
            override suspend fun sendRequest(request: DaemonIpcRequest, timeoutMs: Long) = DaemonIpcResponse.error(request.id, "na")
            override fun publishEvent(event: DaemonIpcEvent) = false
            override fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit = {}
        }
        val defaultStderrCode = DaemonHost(
            bridge = DaemonIpcBridge(failStartTransport),
            service = service
        ).run(DaemonLaunchContract(endpointName = "bind-default-stderr"), registerSignalHandlers = false)
        expect(defaultStderrCode).toEqual(DaemonExitCodes.IPC_BIND_FAILED)

        val throwFailCode = DaemonHost(
            bridge = DaemonIpcBridge(throwStartTransport),
            service = service,
            stderrWriter = { bindErrors += it }
        ).run(DaemonLaunchContract(endpointName = "bind-throw"), registerSignalHandlers = false)
        expect(throwFailCode).toEqual(DaemonExitCodes.IPC_BIND_FAILED)
        expect(bindErrors.any { it.contains("bind-boom") }).toBe(true)
    }
}
