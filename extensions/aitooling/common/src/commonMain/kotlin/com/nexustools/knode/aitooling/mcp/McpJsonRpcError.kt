package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryValue

/**
 * JSON-RPC 2.0 error payload carried on failed [McpJsonRpcMessage.Response] frames.
 */
data class McpJsonRpcError(
    val code: Int,
    val message: String,
    val data: BinaryValue? = null
) {
    fun toBinaryValue(): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "code" to BinaryValue.ofInt(code),
            "message" to BinaryValue.ofString(message)
        )
        if (data != null && !data.isNull) {
            fields["data"] = data
        }
        return BinaryValue.ofObject(fields)
    }

    companion object {
        fun fromBinaryValue(value: BinaryValue): McpJsonRpcError {
            if (!value.isObject && !value.isMap) {
                throw McpException(
                    message = "Invalid JSON-RPC error object",
                    rpcCode = McpProtocolConstants.ERROR_INVALID_REQUEST
                )
            }
            val errCode = value["code"]?.let { if (it.isNull) null else it.asInt() }
                ?: McpProtocolConstants.ERROR_INTERNAL
            val msg = value["message"]?.asString() ?: "Unknown MCP JSON-RPC error"
            val dataVal = value["data"]?.takeIf { !it.isNull }
            return McpJsonRpcError(code = errCode, message = msg, data = dataVal)
        }
    }
}
