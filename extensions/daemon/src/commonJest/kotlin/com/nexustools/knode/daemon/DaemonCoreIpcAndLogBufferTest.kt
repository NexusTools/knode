package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import kotlinx.coroutines.CancellationException
import com.nexustools.knode.nulllogger.LoggerLevel
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

private class FakeBridgeDaemonService : DaemonIpcService {
    val logBuffer = DaemonLogBuffer(200)
    val config = linkedMapOf<String, Any?>("mode" to "normal", "workers" to 2)
    val triggeredActions = mutableListOf<Pair<String, BinaryValue>>()
    var shutdownRequested = false
    var failHealth = false

    override suspend fun health(): DaemonHealthSnapshot {
        if (failHealth) {
            throw IllegalStateException("Health probe failed")
        }
        return DaemonHealthSnapshot(
            state = DaemonLifecycleState.RUNNING,
            healthy = true,
            latencyMs = 4L,
            pid = 4242L,
            message = "OK"
        )
    }

    override suspend fun metrics(): DaemonMetricsSnapshot = DaemonMetricsSnapshot(
        daemonId = "ipc-unit",
        state = DaemonLifecycleState.RUNNING,
        pid = 4242L,
        uptimeMs = 1_234L,
        ipcConnected = true,
        customMetrics = mapOf("queue" to "7")
    )

    override suspend fun logs(
        minimumLevel: DaemonLogLevel,
        searchQuery: String,
        limit: Int
    ): List<DaemonLogEntry> = logBuffer.filter(minimumLevel, searchQuery).takeLast(limit.coerceAtLeast(1))

    override suspend fun getConfig(): Map<String, Any?> = LinkedHashMap(config)

    override suspend fun updateConfig(values: Map<String, Any?>): Boolean {
        if (values["reject"] == true) return false
        config.putAll(values)
        return true
    }

    override suspend fun triggerAction(actionId: String, payload: BinaryValue): Boolean {
        if (actionId != "reload") return false
        triggeredActions += actionId to payload
        return true
    }

    override suspend fun shutdown(gracefulTimeoutMs: Long): Boolean {
        shutdownRequested = true
        return true
    }
}

@JestSuite
val daemonCoreIpcAndLogBufferSuite: JestSuiteNode = jestSuite("DaemonCoreIpcAndLogBufferTest") {

    it("DaemonLogBuffer enforces ring-buffer capacity, filters by severity and query, notifies append listeners, and exports text") {
        val buffer = DaemonLogBuffer(capacity = 3)
        val observed = mutableListOf<String>()
        val unsub = buffer.onAppend { entry -> observed += entry.message }

        buffer.append(DaemonLogLevel.TRACE, "net", "trace frame", 10L)
        buffer.append(DaemonLogLevel.DEBUG, "ipc", "debug handshake", 20L)
        buffer.append(DaemonLogLevel.INFO, "worker", "started job alpha", 30L)
        buffer.append(DaemonLogLevel.ERROR, "worker", "failed job beta", 40L)

        expect(observed.size).toEqual(4)
        expect(buffer.size).toEqual(3)
        expect(buffer.snapshot().first().level).toEqual(DaemonLogLevel.DEBUG)
        expect(buffer.tail(2).size).toEqual(2)
        expect(buffer.tail(0).isEmpty()).toBe(true)

        val warnAndAbove = buffer.filter(minimumLevel = DaemonLogLevel.WARN)
        expect(warnAndAbove.size).toEqual(1)
        expect(warnAndAbove[0].message).toBe("failed job beta")

        val searchMatches = buffer.filter(minimumLevel = DaemonLogLevel.DEBUG, searchQuery = "ALPHA")
        expect(searchMatches.size).toEqual(1)
        expect(searchMatches[0].source).toBe("worker")

        val exported = buffer.exportText(minimumLevel = DaemonLogLevel.INFO)
        expect(exported.contains("started job alpha")).toBe(true)
        expect(exported.contains("failed job beta")).toBe(true)
        expect(exported.contains("debug handshake")).toBe(false)

        unsub()
        buffer.append(DaemonLogLevel.INFO, "worker", "after unsub", 50L)
        expect(observed.size).toEqual(4)

        buffer.clear()
        expect(buffer.size).toEqual(0)
    }

    it("DaemonLogLevel maps FATAL and LoggerLevel conversions, and DaemonLogBuffer supports scopeQuery and since cursors") {
        expect(DaemonLogLevel.fromLabel("fatal")).toEqual(DaemonLogLevel.FATAL)
        expect(DaemonLogLevel.FATAL.toLoggerLevel()).toEqual(LoggerLevel.FATAL)
        expect(DaemonLogLevel.fromLoggerLevel(LoggerLevel.GEARS)).toEqual(DaemonLogLevel.TRACE)
        expect(DaemonLogLevel.fromLoggerLevel(LoggerLevel.DEBUGGING)).toEqual(DaemonLogLevel.DEBUG)
        expect(DaemonLogLevel.fromLoggerLevel(LoggerLevel.PERFORMANCE)).toEqual(DaemonLogLevel.INFO)
        expect(DaemonLogLevel.fromLoggerLevel(LoggerLevel.TIMER)).toEqual(DaemonLogLevel.INFO)
        expect(DaemonLogLevel.fromLoggerLevel(LoggerLevel.INFORMATION)).toEqual(DaemonLogLevel.INFO)
        expect(DaemonLogLevel.fromLoggerLevel(LoggerLevel.WARNING)).toEqual(DaemonLogLevel.WARN)
        expect(DaemonLogLevel.fromLoggerLevel(LoggerLevel.ERROR)).toEqual(DaemonLogLevel.ERROR)
        expect(DaemonLogLevel.fromLoggerLevel(LoggerLevel.FATAL)).toEqual(DaemonLogLevel.FATAL)

        val buffer = DaemonLogBuffer(capacity = 10)
        buffer.appendEntry(
            DaemonLogEntry(
                timestampMs = 10L,
                level = DaemonLogLevel.DEBUG,
                source = "http:auth",
                message = "token checked",
                scopes = listOf("http", "auth"),
                rawScopes = listOf("cyan:http", "auth"),
                loggerLevel = LoggerLevel.DEBUGGING.name
            )
        )
        buffer.appendEntry(
            DaemonLogEntry(
                timestampMs = 20L,
                level = DaemonLogLevel.WARN,
                source = "sync:worker",
                message = "retrying chunk",
                scopes = listOf("sync", "worker"),
                rawScopes = listOf("yellow:sync", "worker"),
                loggerLevel = LoggerLevel.WARNING.name
            )
        )
        buffer.appendEntry(
            DaemonLogEntry(
                timestampMs = 30L,
                level = DaemonLogLevel.FATAL,
                source = "sync:db",
                message = "corrupt index",
                scopes = listOf("sync", "db"),
                rawScopes = listOf("red:sync", "db"),
                loggerLevel = LoggerLevel.FATAL.name
            )
        )

        val syncLogs = buffer.filter(minimumLevel = DaemonLogLevel.INFO, scopeQuery = "SYNC")
        expect(syncLogs.map { it.sequence }).toEqual(listOf(2L, 3L))
        expect(buffer.exportText(scopeQuery = "auth")).toContain("token checked")
        expect(buffer.since(afterSequence = 1L, scopeQuery = "sync", limit = 1).map { it.sequence }).toEqual(listOf(2L))
        expect(buffer.since(afterSequence = 1L, minimumLevel = DaemonLogLevel.FATAL).map { it.sequence }).toEqual(listOf(3L))
    }

    it("DaemonIpcBridge serves DaemonIpcService with aliases, concurrent ops, error propagation, and event publishing", timeoutMs = 5_000L) {
        val bridge = DaemonIpcBridge.createInMemory()
        val service = FakeBridgeDaemonService()
        service.logBuffer.append(DaemonLogLevel.INFO, "unit", "hello over ipc", 100L)

        val receivedEvents = mutableListOf<DaemonIpcEvent>()
        bridge.onEvent { ev -> receivedEvents += ev }

        expect(bridge.startServer("ipc-unit-channel")).toBe(true)
        bridge.serve(
            service = service,
            aliases = mapOf(DaemonIpcOp.PING to listOf("legacy.ping"))
        )
        expect(bridge.connectClient("ipc-unit-channel")).toBe(true)

        val health = bridge.ping()
        expect(health.state).toEqual(DaemonLifecycleState.RUNNING)
        expect(health.healthy).toBe(true)
        expect(health.pid).toEqual(4242L)

        // Alias op routes to PING handler
        val aliasResp = bridge.requestRaw("legacy.ping")
        expect(aliasResp.ok).toBe(true)
        expect(DaemonIpcBridge.decodeHealthSnapshot(aliasResp.payload).pid).toEqual(4242L)

        val metrics = bridge.getStatus()
        expect(metrics.daemonId).toBe("ipc-unit")
        expect(metrics.ipcConnected).toBe(true)
        expect(metrics.customMetrics["queue"]).toBe("7")

        val logs = bridge.getLogs(minimumLevel = DaemonLogLevel.INFO)
        expect(logs.any { it.message == "hello over ipc" }).toBe(true)

        // Encodes and decodes scopes, rawScopes, and loggerLevel while remaining backward-compatible
        service.logBuffer.appendEntry(
            DaemonLogEntry(
                timestampMs = 105L,
                level = DaemonLogLevel.WARN,
                source = "media:transcode",
                message = "slow frame",
                scopes = listOf("media", "transcode"),
                rawScopes = listOf("yellow:media", "transcode"),
                loggerLevel = LoggerLevel.WARNING.name
            )
        )
        val scopedLogs = bridge.getLogs(
            minimumLevel = DaemonLogLevel.WARN,
            afterSequence = 1L,
            scopeQuery = "transcode"
        )
        expect(scopedLogs.size).toEqual(1)
        expect(scopedLogs[0].scopes).toEqual(listOf("media", "transcode"))
        expect(scopedLogs[0].rawScopes).toEqual(listOf("yellow:media", "transcode"))
        expect(scopedLogs[0].loggerLevel).toBe(LoggerLevel.WARNING.name)

        val legacyDecoded = DaemonIpcBridge.decodeLogEntry(
            BinaryValue.ofObject(
                mapOf(
                    "sequence" to BinaryValue.ofLong(9L),
                    "timestampMs" to BinaryValue.ofLong(99L),
                    "level" to BinaryValue.ofString("ERROR"),
                    "source" to BinaryValue.ofString("legacy"),
                    "message" to BinaryValue.ofString("old payload")
                )
            )
        )
        expect(legacyDecoded).toBeNotNull()
        expect(legacyDecoded!!.scopes.isEmpty()).toBe(true)
        expect(legacyDecoded.loggerLevel).toBe("ERROR")

        expect(bridge.updateConfig(mapOf("mode" to "fast"))).toBe(true)
        expect(bridge.updateConfig(mapOf("reject" to true))).toBe(false)
        expect(bridge.getConfig()["mode"]).toBe("fast")

        expect(bridge.triggerAction("reload", args = mapOf("scope" to "full"))).toBe(true)
        expect(service.triggeredActions.last().second["scope"]?.asString()).toBe("full")
        expect(bridge.triggerAction("unknown-op")).toBe(false)

        // Concurrent requests all resolve with matching IDs
        val concurrentResults = coroutineScope {
            (1..8).map { idx ->
                async {
                    val snap = bridge.getStatus()
                    idx to snap.daemonId
                }
            }.awaitAll()
        }
        expect(concurrentResults.size).toEqual(8)
        expect(concurrentResults.all { it.second == "ipc-unit" }).toBe(true)

        // Unregistered op and throwing handler propagate IPC errors cleanly
        val unknownResp = bridge.requestRaw("daemon.nonexistent")
        expect(unknownResp.ok).toBe(false)
        expect(unknownResp.error?.contains("No IPC handler registered")).toBe(true)

        service.failHealth = true
        val errResp = bridge.requestRaw(DaemonIpcOp.PING)
        expect(errResp.ok).toBe(false)
        expect(errResp.error).toBe("Health probe failed")
        service.failHealth = false

        // Event publishing helpers emit EVENT_* frames
        expect(bridge.publishState(DaemonLifecycleState.RUNNING, "ready", DaemonLifecycleState.STARTING)).toBe(true)
        expect(bridge.publishLog(DaemonLogEntry(1L, 120L, DaemonLogLevel.WARN, "unit", "streamed event log"))).toBe(true)
        expect(bridge.publishHealth(health)).toBe(true)
        expect(bridge.publishMetrics(metrics)).toBe(true)

        val names = receivedEvents.map { it.eventName }
        expect(DaemonIpcOp.EVENT_STATE in names).toBe(true)
        expect(DaemonIpcOp.EVENT_LOG in names).toBe(true)
        expect(DaemonIpcOp.EVENT_HEALTH in names).toBe(true)
        expect(DaemonIpcOp.EVENT_METRICS in names).toBe(true)

        expect(bridge.shutdown()).toBe(true)
        expect(service.shutdownRequested).toBe(true)

        bridge.close()
    }

    it("UnsupportedDaemonIpcTransport fails fast with DaemonUnsupportedException") {
        val transport = UnsupportedDaemonIpcTransport()
        expect(transport.isSupported).toBe(false)
        expect(transport.isServerRunning).toBe(false)
        expect(transport.isClientConnected).toBe(false)
        expect(transport.resolvedEndpoint).toBeNull()

        fun expectUnsupported(block: () -> Unit) {
            var caught: DaemonUnsupportedException? = null
            try {
                block()
            } catch (e: DaemonUnsupportedException) {
                caught = e
            }
            expect(caught).toBeNotNull()
            expect(caught is KNodeUnsupportedCapabilityException).toBe(true)
            expect(caught?.code).toBe("ERR_DAEMON_UNSUPPORTED")
        }

        expectUnsupported { transport.startServer("ep", "") { req -> DaemonIpcResponse.ok(req.id) } }
        expectUnsupported { transport.connectClient("ep", "", 500) }
        expectUnsupported { transport.publishEvent(DaemonIpcEvent("test")) }
        expectUnsupported { transport.onEvent {} }

        val resp = transport.sendRequest(DaemonIpcRequest(id = 1L, op = DaemonIpcOp.PING))
        expect(resp.ok).toBe(false)
        expect(resp.error).toBe("Local daemon IPC is unsupported on this target.")
    }

    it("DaemonIpcBridge propagates CancellationException instead of swallowing it as an error response", timeoutMs = 5_000L) {
        var capturedHandler: (suspend (DaemonIpcRequest) -> DaemonIpcResponse)? = null
        val captureTransport = object : DaemonIpcTransport {
            override val isSupported: Boolean = true
            override val isServerRunning: Boolean = false
            override val isClientConnected: Boolean = false
            override val resolvedEndpoint: String? = null
            override fun startServer(
                endpointName: String,
                runtimeDir: String,
                onRequest: suspend (DaemonIpcRequest) -> DaemonIpcResponse
            ): Boolean {
                capturedHandler = onRequest
                return true
            }
            override fun stopServer() {}
            override fun connectClient(endpointName: String, runtimeDir: String, timeoutMs: Int): Boolean = false
            override fun disconnectClient() {}
            override suspend fun sendRequest(request: DaemonIpcRequest, timeoutMs: Long): DaemonIpcResponse =
                DaemonIpcResponse.error(request.id, "unused")
            override fun publishEvent(event: DaemonIpcEvent): Boolean = false
            override fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit = {}
        }
        val bridge = DaemonIpcBridge(captureTransport)
        bridge.registerHandler("cancel.op") {
            throw CancellationException("caller cancelled")
        }
        expect(bridge.startServer("cancel-ep")).toBe(true)
        var rethrown = false
        try {
            capturedHandler!!.invoke(DaemonIpcRequest(id = 9L, op = "cancel.op"))
        } catch (_: CancellationException) {
            rethrown = true
        }
        expect(rethrown).toBe(true)
        bridge.close()
    }

    it("DaemonIpcPendingRegistry.failAllPending completes multiple in-flight requests without ConcurrentModificationException") {
        val registry = DaemonIpcPendingRegistry(KNodePlatformLock())
        val first = registry.registerPending(10L)
        val second = registry.registerPending(11L)
        val third = registry.registerPending(12L)

        registry.failAllPending("IPC client disconnected.")

        expect(first.isCompleted).toBe(true)
        expect(second.isCompleted).toBe(true)
        expect(third.isCompleted).toBe(true)

        val responses = awaitAll(first, second, third)
        expect(responses.map { it.replyToId }).toEqual(listOf(10L, 11L, 12L))
        for (response in responses) {
            expect(response.ok).toBe(false)
            expect(response.error).toBe("IPC client disconnected.")
        }
    }
}
