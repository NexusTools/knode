package com.nexustools.knode.daemon

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Typed client/server local IPC bridge over `knode:extensions:ipc` and `knode:extensions:binarycodecs`
 * supporting `ping`, `status`, `get-logs`, `get-config`, `update-config`, `trigger-action`, `shutdown`,
 * and event streaming, plus [InMemoryDaemonIpcTransport] for deterministic cross-platform tests.
 */
class DaemonIpcBridge(
    val transport: DaemonIpcTransport = PlatformDaemonIpcTransportFactory.createTransport()
) {
    private val lock = KNodePlatformLock()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val requestHandlers = linkedMapOf<String, suspend (DaemonIpcRequest) -> DaemonIpcResponse>()
    private val eventListeners = mutableListOf<(DaemonIpcEvent) -> Unit>()
    private var transportEventDispose: (() -> Unit)? = null
    private var nextRequestId: Long = 1L

    val isSupported: Boolean
        get() = transport.isSupported

    val isServerRunning: Boolean
        get() = transport.isServerRunning

    val isClientConnected: Boolean
        get() = transport.isClientConnected

    val resolvedEndpoint: String?
        get() = transport.resolvedEndpoint

    fun registerHandler(
        op: String,
        handler: suspend (DaemonIpcRequest) -> DaemonIpcResponse
    ) {
        lock.withLock {
            requestHandlers[op] = handler
        }
    }

    fun unregisterHandler(op: String) {
        lock.withLock {
            requestHandlers.remove(op)
        }
    }

    fun startServer(
        endpointName: String,
        runtimeDir: String = ""
    ): Boolean {
        val started = transport.startServer(endpointName, runtimeDir) { request ->
            handleInboundRequest(request)
        }
        if (started) {
            ensureTransportEventRelay()
        }
        return started
    }

    suspend fun startServerAsync(
        endpointName: String,
        runtimeDir: String = ""
    ): Boolean {
        val started = transport.startServerAsync(endpointName, runtimeDir) { request ->
            handleInboundRequest(request)
        }
        if (started) {
            ensureTransportEventRelay()
        }
        return started
    }

    fun stopServer() {
        transport.stopServer()
    }

    fun connectClient(
        endpointName: String,
        runtimeDir: String = "",
        timeoutMs: Int = 5_000
    ): Boolean {
        val ok = transport.connectClient(endpointName, runtimeDir, timeoutMs)
        if (ok) {
            ensureTransportEventRelay()
        }
        return ok
    }

    suspend fun connectClientAsync(
        endpointName: String,
        runtimeDir: String = "",
        timeoutMs: Int = 5_000
    ): Boolean {
        val ok = transport.connectClientAsync(endpointName, runtimeDir, timeoutMs)
        if (ok) {
            ensureTransportEventRelay()
        }
        return ok
    }

    fun disconnectClient() {
        transport.disconnectClient()
    }

    fun publishEvent(
        eventName: String,
        payload: BinaryValue = BinaryValue.Null
    ): Boolean = transport.publishEvent(
        DaemonIpcEvent(
            eventName = eventName,
            payload = payload,
            timestampMs = KNodeEventLoop.default.hook.currentTimeMillis()
        )
    )

    fun onEvent(listener: (DaemonIpcEvent) -> Unit): () -> Unit {
        ensureTransportEventRelay()
        lock.withLock {
            eventListeners.add(listener)
        }
        return {
            lock.withLock {
                eventListeners.remove(listener)
            }
        }
    }

    fun onResponseFlushed(listener: (DaemonIpcRequest, DaemonIpcResponse) -> Unit): () -> Unit =
        transport.onResponseFlushed(listener)

    fun serve(
        service: DaemonIpcService,
        aliases: Map<String, List<String>> = emptyMap()
    ) {
        fun registerWithAliases(
            canonicalOp: String,
            handler: suspend (DaemonIpcRequest) -> DaemonIpcResponse
        ) {
            registerHandler(canonicalOp, handler)
            for (alias in aliases[canonicalOp].orEmpty()) {
                val trimmed = alias.trim()
                if (trimmed.isNotEmpty()) {
                    registerHandler(trimmed, handler)
                }
            }
        }

        registerWithAliases(DaemonIpcOp.PING) { req ->
            DaemonIpcResponse.ok(req.id, encodeHealthSnapshot(service.health()))
        }
        registerWithAliases(DaemonIpcOp.STATUS) { req ->
            DaemonIpcResponse.ok(req.id, encodeMetricsSnapshot(service.metrics()))
        }
        registerWithAliases(DaemonIpcOp.GET_LOGS) { req ->
            val minLevel = DaemonLogLevel.fromLabel(req.payload["minimumLevel"]?.asString())
            val limit = (req.payload["limit"]?.asInt(500) ?: 500).coerceAtLeast(1)
            val query = req.payload["query"]?.asString().orEmpty()
            val afterSequence = req.payload["afterSequence"]?.asLong(0L) ?: 0L
            val scopeQuery = req.payload["scopeQuery"]?.asString()?.trim().orEmpty()
            val entries = service.logs(minimumLevel = minLevel, searchQuery = query, limit = limit)
                .filter { entry ->
                    entry.sequence > afterSequence &&
                        (scopeQuery.isEmpty() ||
                            entry.source.contains(scopeQuery, ignoreCase = true) ||
                            entry.scopes.any { it.contains(scopeQuery, ignoreCase = true) } ||
                            entry.rawScopes.any { it.contains(scopeQuery, ignoreCase = true) })
                }
                .takeLast(limit)
            val bv = BinaryValue.ofArray(entries.map { encodeLogEntry(it) })
            DaemonIpcResponse.ok(req.id, bv)
        }
        registerWithAliases(DaemonIpcOp.GET_CONFIG) { req ->
            DaemonIpcResponse.ok(req.id, BinaryValue.fromAny(service.getConfig()))
        }
        registerWithAliases(DaemonIpcOp.UPDATE_CONFIG) { req ->
            @Suppress("UNCHECKED_CAST")
            val rawMap = req.payload.toPlainValue() as? Map<String, Any?> ?: emptyMap()
            val accepted = service.updateConfig(rawMap)
            if (accepted) {
                DaemonIpcResponse.ok(req.id, BinaryValue.ofBoolean(true))
            } else {
                DaemonIpcResponse.error(req.id, "Configuration update rejected.")
            }
        }
        registerWithAliases(DaemonIpcOp.TRIGGER_ACTION) { req ->
            val actionId = req.payload["actionId"]?.asString().orEmpty()
            val actionPayload = req.payload["payload"]?.takeIf { !it.isNull }
                ?: req.payload["args"]
                ?: BinaryValue.Null
            val handled = service.triggerAction(actionId, actionPayload)
            if (handled) {
                DaemonIpcResponse.ok(req.id, BinaryValue.ofBoolean(true))
            } else {
                DaemonIpcResponse.error(req.id, "Unknown or unsupported action '$actionId'.")
            }
        }
        registerWithAliases(DaemonIpcOp.SHUTDOWN) { req ->
            val graceMs = req.payload["gracefulTimeoutMs"]?.asLong(5_000L) ?: 5_000L
            val accepted = service.shutdown(graceMs)
            if (accepted) {
                DaemonIpcResponse.ok(req.id, BinaryValue.ofBoolean(true))
            } else {
                DaemonIpcResponse.error(req.id, "Shutdown rejected.")
            }
        }
    }

    fun publishState(
        state: DaemonLifecycleState,
        reason: String? = null,
        previous: DaemonLifecycleState? = null
    ): Boolean {
        if (!isServerRunning) return false
        val map = linkedMapOf<String, BinaryValue>(
            "current" to BinaryValue.ofString(state.name),
            "reason" to (reason?.let { BinaryValue.ofString(it) } ?: BinaryValue.Null)
        )
        if (previous != null) {
            map["previous"] = BinaryValue.ofString(previous.name)
        }
        return publishEvent(DaemonIpcOp.EVENT_STATE, BinaryValue.ofObject(map))
    }

    fun publishLog(entry: DaemonLogEntry): Boolean =
        if (isServerRunning) publishEvent(DaemonIpcOp.EVENT_LOG, encodeLogEntry(entry)) else false

    fun publishHealth(snapshot: DaemonHealthSnapshot): Boolean =
        if (isServerRunning) publishEvent(DaemonIpcOp.EVENT_HEALTH, encodeHealthSnapshot(snapshot)) else false

    fun publishMetrics(snapshot: DaemonMetricsSnapshot): Boolean =
        if (isServerRunning) publishEvent(DaemonIpcOp.EVENT_METRICS, encodeMetricsSnapshot(snapshot)) else false

    suspend fun requestRaw(
        op: String,
        payload: BinaryValue = BinaryValue.Null,
        headers: Map<String, String> = emptyMap(),
        timeoutMs: Long = 5_000L
    ): DaemonIpcResponse {
        val reqId = lock.withLock { nextRequestId++ }
        val request = DaemonIpcRequest(
            id = reqId,
            op = op,
            payload = payload,
            headers = headers
        )
        return transport.sendRequest(request, timeoutMs)
    }

    suspend fun ping(timeoutMs: Long = 3_000L): DaemonHealthSnapshot {
        val resp = requestRaw(DaemonIpcOp.PING, BinaryValue.Null, emptyMap(), timeoutMs)
        if (!resp.ok) {
            return DaemonHealthSnapshot(
                state = DaemonLifecycleState.DEGRADED,
                healthy = false,
                message = resp.error ?: "IPC ping failed"
            )
        }
        return decodeHealthSnapshot(resp.payload)
    }

    suspend fun getStatus(timeoutMs: Long = 3_000L): DaemonMetricsSnapshot {
        val resp = requestRaw(DaemonIpcOp.STATUS, BinaryValue.Null, emptyMap(), timeoutMs)
        if (!resp.ok) {
            return DaemonMetricsSnapshot(state = DaemonLifecycleState.DEGRADED)
        }
        return decodeMetricsSnapshot(resp.payload)
    }

    suspend fun getLogs(
        minimumLevel: DaemonLogLevel = DaemonLogLevel.TRACE,
        limit: Int = 500,
        searchQuery: String = "",
        timeoutMs: Long = 5_000L,
        afterSequence: Long = 0L,
        scopeQuery: String = ""
    ): List<DaemonLogEntry> {
        val payload = BinaryValue.ofObject(
            linkedMapOf(
                "minimumLevel" to BinaryValue.ofString(minimumLevel.name),
                "limit" to BinaryValue.ofInt(limit),
                "query" to BinaryValue.ofString(searchQuery),
                "afterSequence" to BinaryValue.ofLong(afterSequence),
                "scopeQuery" to BinaryValue.ofString(scopeQuery)
            )
        )
        val resp = requestRaw(DaemonIpcOp.GET_LOGS, payload, emptyMap(), timeoutMs)
        if (!resp.ok) return emptyList()
        return resp.payload.arrayElements.mapNotNull { decodeLogEntry(it) }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun getConfig(timeoutMs: Long = 5_000L): Map<String, Any?> {
        val resp = requestRaw(DaemonIpcOp.GET_CONFIG, BinaryValue.Null, emptyMap(), timeoutMs)
        if (!resp.ok) return emptyMap()
        return (resp.payload.toPlainValue() as? Map<String, Any?>) ?: emptyMap()
    }

    suspend fun updateConfig(
        values: Map<String, Any?>,
        timeoutMs: Long = 5_000L
    ): Boolean {
        val resp = requestRaw(
            op = DaemonIpcOp.UPDATE_CONFIG,
            payload = BinaryValue.fromAny(values),
            timeoutMs = timeoutMs
        )
        return resp.ok && resp.payload.asBoolean(true)
    }

    suspend fun triggerAction(
        actionId: String,
        args: Map<String, String> = emptyMap(),
        timeoutMs: Long = 5_000L
    ): Boolean {
        val payload = BinaryValue.ofObject(
            linkedMapOf(
                "actionId" to BinaryValue.ofString(actionId),
                "args" to BinaryValue.ofMap(args.mapValues { BinaryValue.ofString(it.value) })
            )
        )
        val resp = requestRaw(DaemonIpcOp.TRIGGER_ACTION, payload, emptyMap(), timeoutMs)
        return resp.ok && resp.payload.asBoolean(true)
    }

    suspend fun triggerActionPayload(
        actionId: String,
        payload: BinaryValue = BinaryValue.Null,
        timeoutMs: Long = 5_000L
    ): Boolean {
        val body = BinaryValue.ofObject(
            linkedMapOf(
                "actionId" to BinaryValue.ofString(actionId),
                "payload" to payload
            )
        )
        val resp = requestRaw(DaemonIpcOp.TRIGGER_ACTION, body, emptyMap(), timeoutMs)
        return resp.ok && resp.payload.asBoolean(true)
    }

    suspend fun shutdown(gracefulTimeoutMs: Long = 5_000L): Boolean {
        val resp = requestRaw(
            op = DaemonIpcOp.SHUTDOWN,
            payload = BinaryValue.ofObject(mapOf("gracefulTimeoutMs" to BinaryValue.ofLong(gracefulTimeoutMs))),
            timeoutMs = gracefulTimeoutMs
        )
        return resp.ok
    }

    fun close() {
        transportEventDispose?.invoke()
        transportEventDispose = null
        lock.withLock {
            eventListeners.clear()
            requestHandlers.clear()
        }
        transport.close()
        scope.cancel()
    }

    private suspend fun handleInboundRequest(request: DaemonIpcRequest): DaemonIpcResponse {
        val handler = lock.withLock { requestHandlers[request.op] }
            ?: return DaemonIpcResponse.error(
                replyToId = request.id,
                message = "No IPC handler registered for '${request.op}'."
            )
        return try {
            handler(request)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            DaemonIpcResponse.error(
                replyToId = request.id,
                message = t.message ?: t::class.simpleName ?: "Handler error"
            )
        }
    }

    private fun ensureTransportEventRelay() {
        val shouldAttach = lock.withLock {
            transportEventDispose == null
        }
        if (shouldAttach) {
            val dispose = transport.onEvent { ev ->
                val listeners = lock.withLock { eventListeners.toList() }
                for (listener in listeners) {
                    listener(ev)
                }
            }
            lock.withLock {
                transportEventDispose = dispose
            }
        }
    }

    companion object {
        fun createInMemory(): DaemonIpcBridge = DaemonIpcBridge(InMemoryDaemonIpcTransport())

        fun encodeHealthSnapshot(snapshot: DaemonHealthSnapshot): BinaryValue = BinaryValue.ofObject(
            linkedMapOf(
                "state" to BinaryValue.ofString(snapshot.state.name),
                "healthy" to BinaryValue.ofBoolean(snapshot.healthy),
                "latencyMs" to BinaryValue.ofLong(snapshot.latencyMs),
                "consecutiveFailures" to BinaryValue.ofInt(snapshot.consecutiveFailures),
                "timestampMs" to BinaryValue.ofLong(snapshot.timestampMs),
                "pid" to (snapshot.pid?.let { BinaryValue.ofLong(it) } ?: BinaryValue.Null),
                "message" to (snapshot.message?.let { BinaryValue.ofString(it) } ?: BinaryValue.Null)
            )
        )

        fun decodeHealthSnapshot(value: BinaryValue): DaemonHealthSnapshot {
            val stateName = value["state"]?.asString().orEmpty()
            val state = DaemonLifecycleState.entries.firstOrNull { it.name == stateName }
                ?: DaemonLifecycleState.UNCONFIGURED
            return DaemonHealthSnapshot(
                state = state,
                healthy = value["healthy"]?.asBoolean(false) ?: false,
                latencyMs = value["latencyMs"]?.asLong(0L) ?: 0L,
                consecutiveFailures = value["consecutiveFailures"]?.asInt(0) ?: 0,
                timestampMs = value["timestampMs"]?.asLong(0L) ?: 0L,
                pid = value["pid"]?.let { if (it.isNull) null else it.asLong() },
                message = value["message"]?.let { if (it.isNull) null else it.asString() }
            )
        }

        fun encodeMetricsSnapshot(snapshot: DaemonMetricsSnapshot): BinaryValue = BinaryValue.ofObject(
            linkedMapOf(
                "daemonId" to BinaryValue.ofString(snapshot.daemonId),
                "state" to BinaryValue.ofString(snapshot.state.name),
                "pid" to (snapshot.pid?.let { BinaryValue.ofLong(it) } ?: BinaryValue.Null),
                "uptimeMs" to BinaryValue.ofLong(snapshot.uptimeMs),
                "restartCount" to BinaryValue.ofInt(snapshot.restartCount),
                "consecutiveCrashCount" to BinaryValue.ofInt(snapshot.consecutiveCrashCount),
                "cpuPercent" to BinaryValue.ofDouble(snapshot.cpuPercent),
                "memoryRssBytes" to BinaryValue.ofLong(snapshot.memoryRssBytes),
                "lastHealthLatencyMs" to BinaryValue.ofLong(snapshot.lastHealthLatencyMs),
                "ipcConnected" to BinaryValue.ofBoolean(snapshot.ipcConnected),
                "customMetrics" to BinaryValue.ofMap(snapshot.customMetrics.mapValues { BinaryValue.ofString(it.value) })
            )
        )

        fun decodeMetricsSnapshot(value: BinaryValue): DaemonMetricsSnapshot {
            val stateName = value["state"]?.asString().orEmpty()
            val state = DaemonLifecycleState.entries.firstOrNull { it.name == stateName }
                ?: DaemonLifecycleState.UNCONFIGURED
            val custom = value["customMetrics"]?.mapEntries
                ?.mapNotNull { (k, v) -> v.asString()?.let { k to it } }
                ?.toMap()
                ?: emptyMap()
            return DaemonMetricsSnapshot(
                daemonId = value["daemonId"]?.asString().orEmpty(),
                state = state,
                pid = value["pid"]?.let { if (it.isNull) null else it.asLong() },
                uptimeMs = value["uptimeMs"]?.asLong(0L) ?: 0L,
                restartCount = value["restartCount"]?.asInt(0) ?: 0,
                consecutiveCrashCount = value["consecutiveCrashCount"]?.asInt(0) ?: 0,
                cpuPercent = value["cpuPercent"]?.asDouble(0.0) ?: 0.0,
                memoryRssBytes = value["memoryRssBytes"]?.asLong(0L) ?: 0L,
                lastHealthLatencyMs = value["lastHealthLatencyMs"]?.asLong(0L) ?: 0L,
                ipcConnected = value["ipcConnected"]?.asBoolean(false) ?: false,
                customMetrics = custom
            )
        }

        fun encodeLogEntry(entry: DaemonLogEntry): BinaryValue = BinaryValue.ofObject(
            linkedMapOf(
                "sequence" to BinaryValue.ofLong(entry.sequence),
                "timestampMs" to BinaryValue.ofLong(entry.timestampMs),
                "level" to BinaryValue.ofString(entry.level.name),
                "source" to BinaryValue.ofString(entry.source),
                "message" to BinaryValue.ofString(entry.message),
                "scopes" to BinaryValue.ofArray(entry.scopes.map { BinaryValue.ofString(it) }),
                "rawScopes" to BinaryValue.ofArray(entry.rawScopes.map { BinaryValue.ofString(it) }),
                "loggerLevel" to BinaryValue.ofString(entry.loggerLevel)
            )
        )

        fun decodeLogEntry(value: BinaryValue): DaemonLogEntry? {
            if (!value.isObject && !value.isMap) return null
            val level = DaemonLogLevel.fromLabel(value["level"]?.asString())
            val scopes = value["scopes"]?.arrayElements?.mapNotNull { it.asString() } ?: emptyList()
            val rawScopes = value["rawScopes"]?.arrayElements?.mapNotNull { it.asString() } ?: emptyList()
            val loggerLevel = value["loggerLevel"]?.asString()?.takeIf { it.isNotBlank() } ?: level.name
            return DaemonLogEntry(
                sequence = value["sequence"]?.asLong(0L) ?: 0L,
                timestampMs = value["timestampMs"]?.asLong(0L) ?: 0L,
                level = level,
                source = value["source"]?.asString("stdout") ?: "stdout",
                message = value["message"]?.asString().orEmpty(),
                scopes = scopes,
                rawScopes = rawScopes,
                loggerLevel = loggerLevel
            )
        }
    }
}
