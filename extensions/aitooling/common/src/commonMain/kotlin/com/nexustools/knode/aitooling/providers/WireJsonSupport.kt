package com.nexustools.knode.aitooling.providers

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException

/**
 * Shared JSON argument and tool-response parsing helpers for provider wire adapters.
 */
object WireJsonSupport {
    fun parseToolArgumentsObject(rawArguments: String, toolName: String): BinaryValue {
        val raw = rawArguments.ifBlank { "{}" }
        val parsed = try {
            BinaryObjectCodec.jsonToValue(raw)
        } catch (err: IllegalArgumentException) {
            throw KNodeException(
                message = "Malformed tool-call arguments JSON for tool '$toolName': ${err.message}",
                cause = err,
                code = "ERR_INVALID_TOOL_ARGS"
            )
        }
        if (!parsed.isObject && !parsed.isMap) {
            throw KNodeException(
                message = "Malformed tool-call arguments JSON for tool '$toolName': expected JSON object",
                code = "ERR_INVALID_TOOL_ARGS"
            )
        }
        return parsed
    }

    fun parseToolResponseObject(rawContent: String?, toolName: String): BinaryValue {
        val trimmed = rawContent?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return BinaryValue.ofObject(emptyMap())
        }
        val parsed = try {
            BinaryObjectCodec.jsonToValue(trimmed)
        } catch (err: IllegalArgumentException) {
            if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                throw KNodeException(
                    message = "Malformed tool-result JSON for tool '$toolName': ${err.message}",
                    cause = err,
                    code = "ERR_INVALID_TOOL_RESULT"
                )
            }
            return BinaryValue.ofObject(mapOf("result" to BinaryValue.ofString(rawContent.orEmpty())))
        }
        return if (parsed.isObject || parsed.isMap) parsed else BinaryValue.ofObject(mapOf("result" to parsed))
    }
}
