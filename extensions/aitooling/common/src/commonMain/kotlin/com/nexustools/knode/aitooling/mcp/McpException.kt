package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised by MCP transport, protocol codec, client, and server operations.
 */
class McpException(
    override val message: String,
    val rpcCode: Int? = null,
    val data: BinaryValue? = null,
    override val cause: Throwable? = null,
    override val code: String? = rpcCode?.let { "ERR_MCP_RPC_$it" } ?: "ERR_MCP"
) : KNodeException(
    message = message,
    cause = cause,
    code = code
)
