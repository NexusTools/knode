package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.io.KNodeDisposable
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/**
 * Stateful MCP JSON-RPC client supporting initialization, tool/resource/prompt discovery
 * and invocation, notification listening, cursor pagination, and request cancellation.
 */
class McpClient(
    private val transport: McpTransport,
    private val onNotification: (suspend (McpJsonRpcMessage.Notification) -> Unit)? = null,
    private val requestTimeoutMs: Long = 30_000L
) : AutoCloseable {
    private val stateLock = KNodePlatformLock()
    private val pending = LinkedHashMap<String, CompletableDeferred<McpJsonRpcMessage.Response>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var readerJob: Job? = null
    private var nextRequestId: Long = 0L
    private var closed: Boolean = false

    var initializeResult: McpInitializeResult? = null
        private set

    private fun ensureReaderStarted() {
        val shouldLaunch = stateLock.withLock {
            if (closed) {
                throw McpException("MCP client is closed")
            }
            if (readerJob == null) {
                true
            } else {
                false
            }
        }
        if (!shouldLaunch) return

        val job = scope.launch {
            runReceiveLoop()
        }
        stateLock.withLock {
            if (readerJob == null && !closed) {
                readerJob = job
            } else {
                job.cancel()
            }
        }
    }

    private suspend fun runReceiveLoop() {
        try {
            while (!stateLock.withLock { closed }) {
                val msg = transport.receive() ?: break
                when (msg) {
                    is McpJsonRpcMessage.Response -> {
                        val key = McpJsonRpcCodec.idKey(msg.id)
                        val deferred = stateLock.withLock { pending.remove(key) }
                        deferred?.complete(msg)
                    }
                    is McpJsonRpcMessage.Notification -> {
                        onNotification?.invoke(msg)
                    }
                    is McpJsonRpcMessage.Request -> {
                        if (msg.method == McpProtocolConstants.METHOD_PING) {
                            transport.send(
                                McpJsonRpcMessage.Response(
                                    id = msg.id,
                                    result = BinaryValue.ofObject(emptyMap())
                                )
                            )
                        } else {
                            KNodeModuleAccess.logger.debug("MCP client ignoring unsolicited server request '${msg.method}'")
                        }
                    }
                }
            }
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            KNodeModuleAccess.logger.warn("MCP client receive loop error:", err.message ?: err.toString())
            failAllPending(
                McpException(
                    message = "MCP transport receive failed: ${err.message ?: err}",
                    cause = err
                )
            )
            return
        }
        failAllPending(McpException("MCP transport closed while awaiting response"))
    }

    private fun failAllPending(error: McpException) {
        val remaining = stateLock.withLock {
            val copy = pending.values.toList()
            pending.clear()
            copy
        }
        for (deferred in remaining) {
            deferred.completeExceptionally(error)
        }
    }

    suspend fun notify(method: String, params: BinaryValue? = null) {
        if (stateLock.withLock { closed }) {
            throw McpException("MCP client is closed")
        }
        transport.send(McpJsonRpcMessage.Notification(method = method, params = params))
    }

    suspend fun request(
        method: String,
        params: BinaryValue? = null,
        signal: KNodeAbortSignal? = null
    ): BinaryValue {
        if (signal?.aborted == true) {
            throw McpException("MCP request '$method' aborted", code = "ERR_ABORTED")
        }
        ensureReaderStarted()

        val deferred = CompletableDeferred<McpJsonRpcMessage.Response>()
        val requestId: BinaryValue
        val key: String
        stateLock.withLock {
            if (closed) {
                throw McpException("MCP client is closed")
            }
            nextRequestId++
            requestId = BinaryValue.ofInt64(nextRequestId)
            key = McpJsonRpcCodec.idKey(requestId)
            pending[key] = deferred
        }

        var abortDisp: KNodeDisposable? = null
        if (signal != null) {
            abortDisp = signal.addAbortListener {
                val removed = stateLock.withLock { pending.remove(key) }
                removed?.completeExceptionally(
                    McpException("MCP request '$method' aborted", code = "ERR_ABORTED")
                )
            }
        }

        try {
            transport.send(
                McpJsonRpcMessage.Request(
                    id = requestId,
                    method = method,
                    params = params
                )
            )
            val response = if (requestTimeoutMs > 0L) {
                try {
                    withTimeout(requestTimeoutMs) {
                        deferred.await()
                    }
                } catch (timeout: TimeoutCancellationException) {
                    throw McpException(
                        message = "MCP request '$method' timed out after ${requestTimeoutMs}ms",
                        cause = timeout,
                        code = "ERR_MCP_TIMEOUT"
                    )
                }
            } else {
                deferred.await()
            }
            val err = response.error
            if (err != null) {
                throw McpException(
                    message = err.message,
                    rpcCode = err.code,
                    data = err.data
                )
            }
            return response.result ?: BinaryValue.ofObject(emptyMap())
        } finally {
            abortDisp?.dispose()
            stateLock.withLock {
                pending.remove(key)
            }
        }
    }

    suspend fun initialize(
        clientName: String = "knode-aitooling",
        clientVersion: String = "2.0.0"
    ): McpInitializeResult {
        val params = BinaryValue.ofObject(
            linkedMapOf(
                "protocolVersion" to BinaryValue.ofString(McpProtocolConstants.PROTOCOL_VERSION),
                "capabilities" to BinaryValue.ofObject(emptyMap()),
                "clientInfo" to BinaryValue.ofObject(
                    linkedMapOf(
                        "name" to BinaryValue.ofString(clientName),
                        "version" to BinaryValue.ofString(clientVersion)
                    )
                )
            )
        )
        val raw = request(McpProtocolConstants.METHOD_INITIALIZE, params)
        val parsed = McpInitializeResult.fromBinaryValue(raw)
        initializeResult = parsed
        notify(McpProtocolConstants.METHOD_NOTIFICATION_INITIALIZED, BinaryValue.ofObject(emptyMap()))
        return parsed
    }

    suspend fun ping() {
        request(McpProtocolConstants.METHOD_PING, BinaryValue.ofObject(emptyMap()))
    }

    suspend fun listTools(): List<McpToolInfo> {
        val out = mutableListOf<McpToolInfo>()
        var cursor: String? = null
        while (true) {
            val params = cursor?.let {
                BinaryValue.ofObject(mapOf("cursor" to BinaryValue.ofString(it)))
            }
            val res = request(McpProtocolConstants.METHOD_TOOLS_LIST, params)
            val items = res["tools"]?.takeIf { it.isArray }?.arrayElements.orEmpty()
            for (item in items) {
                out.add(McpToolInfo.fromBinaryValue(item))
            }
            cursor = res["nextCursor"]?.takeIf { !it.isNull }?.asString()?.takeIf { it.isNotBlank() }
            if (cursor == null) break
        }
        return out
    }

    suspend fun callTool(
        name: String,
        arguments: BinaryValue = BinaryValue.ofObject(emptyMap()),
        signal: KNodeAbortSignal? = null
    ): McpToolCallResult {
        val params = BinaryValue.ofObject(
            linkedMapOf(
                "name" to BinaryValue.ofString(name),
                "arguments" to arguments
            )
        )
        val res = request(McpProtocolConstants.METHOD_TOOLS_CALL, params, signal)
        return McpToolCallResult.fromBinaryValue(res)
    }

    suspend fun listResources(): List<McpResourceInfo> {
        val out = mutableListOf<McpResourceInfo>()
        var cursor: String? = null
        while (true) {
            val params = cursor?.let {
                BinaryValue.ofObject(mapOf("cursor" to BinaryValue.ofString(it)))
            }
            val res = request(McpProtocolConstants.METHOD_RESOURCES_LIST, params)
            val items = res["resources"]?.takeIf { it.isArray }?.arrayElements.orEmpty()
            for (item in items) {
                out.add(McpResourceInfo.fromBinaryValue(item))
            }
            cursor = res["nextCursor"]?.takeIf { !it.isNull }?.asString()?.takeIf { it.isNotBlank() }
            if (cursor == null) break
        }
        return out
    }

    suspend fun readResource(uri: String): List<McpResourceContent> {
        val params = BinaryValue.ofObject(mapOf("uri" to BinaryValue.ofString(uri)))
        val res = request(McpProtocolConstants.METHOD_RESOURCES_READ, params)
        return res["contents"]?.takeIf { it.isArray }?.arrayElements
            ?.map { McpResourceContent.fromBinaryValue(it) }
            .orEmpty()
    }

    suspend fun listPrompts(): List<McpPromptInfo> {
        val out = mutableListOf<McpPromptInfo>()
        var cursor: String? = null
        while (true) {
            val params = cursor?.let {
                BinaryValue.ofObject(mapOf("cursor" to BinaryValue.ofString(it)))
            }
            val res = request(McpProtocolConstants.METHOD_PROMPTS_LIST, params)
            val items = res["prompts"]?.takeIf { it.isArray }?.arrayElements.orEmpty()
            for (item in items) {
                out.add(McpPromptInfo.fromBinaryValue(item))
            }
            cursor = res["nextCursor"]?.takeIf { !it.isNull }?.asString()?.takeIf { it.isNotBlank() }
            if (cursor == null) break
        }
        return out
    }

    suspend fun getPrompt(
        name: String,
        arguments: Map<String, String> = emptyMap()
    ): McpPromptResult {
        val fields = linkedMapOf<String, BinaryValue>(
            "name" to BinaryValue.ofString(name)
        )
        if (arguments.isNotEmpty()) {
            fields["arguments"] = BinaryValue.ofObject(
                arguments.mapValues { BinaryValue.ofString(it.value) }
            )
        }
        val res = request(McpProtocolConstants.METHOD_PROMPTS_GET, BinaryValue.ofObject(fields))
        return McpPromptResult.fromBinaryValue(res)
    }

    override fun close() {
        val shouldClose = stateLock.withLock {
            if (closed) {
                false
            } else {
                closed = true
                true
            }
        }
        if (shouldClose) {
            failAllPending(McpException("MCP client closed"))
            readerJob?.cancel()
            scope.cancel()
            transport.close()
        }
    }
}
