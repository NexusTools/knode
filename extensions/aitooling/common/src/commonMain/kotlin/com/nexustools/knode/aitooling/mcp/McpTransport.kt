package com.nexustools.knode.aitooling.mcp

/**
 * Bidirectional JSON-RPC message transport for MCP clients and servers.
 */
interface McpTransport : AutoCloseable {
    suspend fun send(message: McpJsonRpcMessage)
    suspend fun receive(): McpJsonRpcMessage?
    override fun close()
}
