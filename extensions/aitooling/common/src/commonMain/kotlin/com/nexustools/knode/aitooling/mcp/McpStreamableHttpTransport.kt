package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.aitooling.providers.SseLineReader
import com.nexustools.knode.api.KNodeFetchModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.model.KNodeFetchRequestInit
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException

/**
 * Portable MCP Streamable HTTP (`2025-03-26`) transport over [KNodeFetchModule].
 *
 * Supports `Mcp-Session-Id` negotiation, `Accept: application/json, text/event-stream`,
 * both JSON and SSE response payloads, and [KNodeAbortSignal] cancellation.
 */
class McpStreamableHttpTransport(
    private val endpointUrl: String,
    private val headers: Map<String, String> = emptyMap(),
    private val fetchModule: KNodeFetchModule = KNodeModuleAccess.fetch(),
    private val signal: KNodeAbortSignal? = null
) : McpTransport {
    private val stateLock = KNodePlatformLock()
    private val incomingQueue = Channel<McpJsonRpcMessage>(Channel.UNLIMITED)
    private var closed = false
    private var currentSessionId: String? = null

    val sessionId: String?
        get() = stateLock.withLock { currentSessionId }

    override suspend fun send(message: McpJsonRpcMessage) {
        if (stateLock.withLock { closed }) {
            throw McpException("MCP Streamable HTTP transport is closed")
        }
        if (signal?.aborted == true) {
            throw McpException("MCP Streamable HTTP request aborted", code = "ERR_ABORTED")
        }

        val reqHeaders = LinkedHashMap<String, String>(headers.size + 4)
        for ((k, v) in headers) {
            reqHeaders[k] = v
        }
        reqHeaders["Content-Type"] = "application/json"
        reqHeaders["Accept"] = "application/json, text/event-stream"
        stateLock.withLock { currentSessionId }?.let { sid ->
            reqHeaders["Mcp-Session-Id"] = sid
        }

        val bodyJson = McpJsonRpcCodec.encode(message)
        val response = try {
            fetchModule.fetch(
                endpointUrl,
                KNodeFetchRequestInit(
                    method = "POST",
                    headers = reqHeaders,
                    body = KNodeBuffer.from(bodyJson),
                    signal = signal
                )
            ).await()
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            if (err is McpException) throw err
            throw McpException(
                message = "MCP HTTP POST failed for $endpointUrl: ${err.message ?: err}",
                cause = err
            )
        }

        val respSessionId = response.headers.get("Mcp-Session-Id")?.trim()?.takeIf { it.isNotEmpty() }
        if (respSessionId != null) {
            stateLock.withLock {
                currentSessionId = respSessionId
            }
        }

        if (!response.ok) {
            val errBody = SseLineReader.readErrorBody(response)
            val suffix = if (errBody.isNotEmpty()) ": ${errBody.take(300)}" else ""
            throw McpException("MCP HTTP ${response.status} from $endpointUrl$suffix")
        }

        if (response.status == 202 || response.status == 204) {
            return
        }

        val contentType = response.headers.get("Content-Type")?.lowercase().orEmpty()
        if (contentType.contains("text/event-stream")) {
            val dataLines = mutableListOf<String>()
            suspend fun flushEvent() {
                if (dataLines.isEmpty()) return
                val payload = dataLines.joinToString("\n").trim()
                dataLines.clear()
                if (payload.isEmpty() || payload == "[DONE]") return
                enqueueJsonPayload(payload)
            }

            SseLineReader.streamLines(response, signal) { rawLine ->
                val line = rawLine.trimEnd('\r')
                when {
                    line.isEmpty() -> flushEvent()
                    line.startsWith(":") -> Unit
                    line.startsWith("data:") -> {
                        dataLines.add(line.removePrefix("data:").trimStart())
                    }
                }
                true
            }
            flushEvent()
            return
        }

        val rawText = response.text().await().trim()
        if (rawText.isEmpty()) {
            return
        }
        enqueueJsonPayload(rawText)
    }

    private suspend fun enqueueJsonPayload(rawJson: String) {
        val parsed = try {
            BinaryObjectCodec.jsonToValue(rawJson)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            throw McpException(
                message = "Malformed MCP HTTP JSON response: ${err.message}",
                rpcCode = McpProtocolConstants.ERROR_PARSE,
                cause = err
            )
        }
        if (parsed.isArray) {
            for (elem in parsed.arrayElements) {
                incomingQueue.send(McpJsonRpcCodec.fromBinaryValue(elem))
            }
        } else {
            incomingQueue.send(McpJsonRpcCodec.fromBinaryValue(parsed))
        }
    }

    override suspend fun receive(): McpJsonRpcMessage? {
        if (stateLock.withLock { closed }) {
            return null
        }
        return try {
            incomingQueue.receive()
        } catch (_: ClosedReceiveChannelException) {
            null
        }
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
            incomingQueue.close()
        }
    }
}
