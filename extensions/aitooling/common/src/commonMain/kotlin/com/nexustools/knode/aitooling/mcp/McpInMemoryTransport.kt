package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ClosedSendChannelException

/**
 * Paired coroutine [Channel]-backed [McpTransport] for in-process client/server bridging and testing.
 */
class McpInMemoryTransport internal constructor(
    private val outgoing: Channel<McpJsonRpcMessage>,
    private val incoming: Channel<McpJsonRpcMessage>
) : McpTransport {
    private val stateLock = KNodePlatformLock()
    private var closed = false

    override suspend fun send(message: McpJsonRpcMessage) {
        val isClosed = stateLock.withLock { closed }
        if (isClosed) {
            throw McpException("In-memory MCP transport is closed")
        }
        try {
            outgoing.send(message)
        } catch (err: ClosedSendChannelException) {
            throw McpException("In-memory MCP transport peer channel is closed", cause = err)
        }
    }

    override suspend fun receive(): McpJsonRpcMessage? {
        if (stateLock.withLock { closed }) {
            return null
        }
        return try {
            incoming.receive()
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
            outgoing.close()
            incoming.close()
        }
    }

    companion object {
        fun createPair(capacity: Int = Channel.UNLIMITED): Pair<McpInMemoryTransport, McpInMemoryTransport> {
            val clientToServer = Channel<McpJsonRpcMessage>(capacity)
            val serverToClient = Channel<McpJsonRpcMessage>(capacity)
            return McpInMemoryTransport(outgoing = clientToServer, incoming = serverToClient) to
                McpInMemoryTransport(outgoing = serverToClient, incoming = clientToServer)
        }
    }
}
