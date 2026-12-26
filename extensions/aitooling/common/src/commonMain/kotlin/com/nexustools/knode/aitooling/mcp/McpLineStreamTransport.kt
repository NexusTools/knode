package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Newline-delimited JSON-RPC transport backed by portable [readLine] and [writeLine] callbacks.
 *
 * Designed so desktop/JVM callers can plug in `KNodeChildProcess` stdio streams while remaining
 * 100% compatible with `:web` and all other KMP targets.
 */
class McpLineStreamTransport(
    private val readLine: suspend () -> String?,
    private val writeLine: suspend (String) -> Unit,
    private val onClose: (() -> Unit)? = null
) : McpTransport {
    private val sendMutex = Mutex()
    private val stateLock = KNodePlatformLock()
    private var closed = false

    override suspend fun send(message: McpJsonRpcMessage) {
        if (stateLock.withLock { closed }) {
            throw McpException("MCP line-stream transport is closed")
        }
        val line = McpJsonRpcCodec.encode(message)
            .replace("\r", "")
            .replace("\n", "")
        sendMutex.withLock {
            if (stateLock.withLock { closed }) {
                throw McpException("MCP line-stream transport is closed")
            }
            writeLine(line)
        }
    }

    override suspend fun receive(): McpJsonRpcMessage? {
        while (!stateLock.withLock { closed }) {
            val raw = readLine() ?: return null
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            return McpJsonRpcCodec.decode(trimmed)
        }
        return null
    }

    override fun close() {
        val shouldInvoke = stateLock.withLock {
            if (closed) {
                false
            } else {
                closed = true
                true
            }
        }
        if (shouldInvoke) {
            onClose?.invoke()
        }
    }
}
