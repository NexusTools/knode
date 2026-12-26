package com.nexustools.knode.aitooling.mcp

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import kotlinx.coroutines.CancellationException

/**
 * JSON-RPC 2.0 serializer and parser for [McpJsonRpcMessage] frames.
 */
object McpJsonRpcCodec {
    fun encode(message: McpJsonRpcMessage): String =
        BinaryObjectCodec.valueToJson(toBinaryValue(message))

    fun toBinaryValue(message: McpJsonRpcMessage): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "jsonrpc" to BinaryValue.ofString(message.jsonrpc)
        )
        when (message) {
            is McpJsonRpcMessage.Request -> {
                fields["id"] = message.id
                fields["method"] = BinaryValue.ofString(message.method)
                if (message.params != null && !message.params.isNull) {
                    fields["params"] = message.params
                }
            }
            is McpJsonRpcMessage.Response -> {
                fields["id"] = message.id
                if (message.error != null) {
                    fields["error"] = message.error.toBinaryValue()
                } else {
                    fields["result"] = message.result ?: BinaryValue.ofObject(emptyMap())
                }
            }
            is McpJsonRpcMessage.Notification -> {
                fields["method"] = BinaryValue.ofString(message.method)
                if (message.params != null && !message.params.isNull) {
                    fields["params"] = message.params
                }
            }
        }
        return BinaryValue.ofObject(fields)
    }

    fun decode(json: String): McpJsonRpcMessage {
        val value = try {
            BinaryObjectCodec.jsonToValue(json)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            throw McpException(
                message = "Malformed MCP JSON-RPC payload: ${err.message}",
                rpcCode = McpProtocolConstants.ERROR_PARSE,
                cause = err
            )
        }
        return fromBinaryValue(value)
    }

    fun fromBinaryValue(value: BinaryValue): McpJsonRpcMessage {
        if (!value.isObject && !value.isMap) {
            throw McpException(
                message = "Expected JSON-RPC object frame",
                rpcCode = McpProtocolConstants.ERROR_INVALID_REQUEST
            )
        }
        val jsonrpc = value["jsonrpc"]?.asString()
        if (jsonrpc != McpProtocolConstants.JSON_RPC_VERSION) {
            throw McpException(
                message = "Unsupported JSON-RPC version '${jsonrpc ?: "missing"}'",
                rpcCode = McpProtocolConstants.ERROR_INVALID_REQUEST
            )
        }

        val method = value["method"]?.asString()
        val idVal = value["id"]?.takeIf { !it.isNull }
        val paramsVal = value["params"]?.takeIf { !it.isNull }

        if (method != null) {
            if (method.isBlank()) {
                throw McpException(
                    message = "JSON-RPC method must not be blank",
                    rpcCode = McpProtocolConstants.ERROR_INVALID_REQUEST
                )
            }
            return if (idVal != null) {
                McpJsonRpcMessage.Request(
                    id = idVal,
                    method = method,
                    params = paramsVal,
                    jsonrpc = jsonrpc
                )
            } else {
                McpJsonRpcMessage.Notification(
                    method = method,
                    params = paramsVal,
                    jsonrpc = jsonrpc
                )
            }
        }

        if (idVal == null) {
            throw McpException(
                message = "JSON-RPC response frame missing 'id'",
                rpcCode = McpProtocolConstants.ERROR_INVALID_REQUEST
            )
        }
        val errVal = value["error"]?.takeIf { !it.isNull }
        val err = errVal?.let { McpJsonRpcError.fromBinaryValue(it) }
        val resVal = if (err == null) value["result"] ?: BinaryValue.ofObject(emptyMap()) else null
        return McpJsonRpcMessage.Response(
            id = idVal,
            result = resVal,
            error = err,
            jsonrpc = jsonrpc
        )
    }

    fun idKey(id: BinaryValue): String = when {
        id.isString -> "s:${id.asString().orEmpty()}"
        id.isInteger -> "i:${id.asLong()}"
        id.isNumber -> "n:${id.asDouble()}"
        else -> "v:${BinaryObjectCodec.valueToJson(id)}"
    }
}
