package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * JSON-RPC 2.0 message frame exchanged over any [McpTransport].
 */
sealed class McpJsonRpcMessage {
    abstract val jsonrpc: String

    data class Request(
        val id: BinaryValue,
        val method: String,
        val params: BinaryValue? = null,
        override val jsonrpc: String = McpProtocolConstants.JSON_RPC_VERSION
    ) : McpJsonRpcMessage() {
        constructor(
            id: String,
            method: String,
            params: BinaryValue? = null
        ) : this(id = BinaryValue.ofString(id), method = method, params = params)

        constructor(
            id: Long,
            method: String,
            params: BinaryValue? = null
        ) : this(id = BinaryValue.ofInt64(id), method = method, params = params)
    }

    data class Response(
        val id: BinaryValue,
        val result: BinaryValue? = null,
        val error: McpJsonRpcError? = null,
        override val jsonrpc: String = McpProtocolConstants.JSON_RPC_VERSION
    ) : McpJsonRpcMessage()

    data class Notification(
        val method: String,
        val params: BinaryValue? = null,
        override val jsonrpc: String = McpProtocolConstants.JSON_RPC_VERSION
    ) : McpJsonRpcMessage()
}
