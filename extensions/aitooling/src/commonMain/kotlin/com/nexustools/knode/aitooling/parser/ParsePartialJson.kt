package com.nexustools.knode.aitooling.parser

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue

private val TRAILING_COMMA_REGEX = Regex(",\\s*$")
private val TRAILING_COLON_REGEX = Regex(":\\s*$")

/**
 * Tolerant partial JSON parser that auto-closes unclosed quotes, arrays, and objects so incomplete
 * streaming tool-call arguments can be rendered live as tokens arrive.
 */
fun parsePartialJson(jsonStr: String): BinaryValue {
    if (jsonStr.isBlank()) return BinaryValue.ofObject(emptyMap())
    tryDecodeJsonObject(jsonStr)?.let { return it }

    var s = jsonStr.trim()
    var inString = false
    var escape = false
    val stack = mutableListOf<Char>()

    for (c in s) {
        if (escape) {
            escape = false
            continue
        }
        if (c == '\\') {
            escape = true
            continue
        }
        if (c == '"') {
            inString = !inString
            continue
        }
        if (!inString) {
            when (c) {
                '{' -> stack.add('}')
                '[' -> stack.add(']')
                '}', ']' -> {
                    if (stack.isNotEmpty() && stack.last() == c) {
                        stack.removeAt(stack.lastIndex)
                    }
                }
            }
        }
    }

    if (inString) {
        if (escape) s += "\\"
        s += "\""
    }
    s = s.replace(TRAILING_COMMA_REGEX, "")
    if (TRAILING_COLON_REGEX.containsMatchIn(s)) {
        s += "null"
    }
    while (stack.isNotEmpty()) {
        s += stack.removeAt(stack.lastIndex)
    }

    return tryDecodeJsonObject(s) ?: BinaryValue.ofObject(emptyMap())
}

private fun tryDecodeJsonObject(raw: String): BinaryValue? {
    return try {
        val decoded = BinaryObjectCodec.jsonToValue(raw)
        if (decoded.isObject || decoded.isMap) decoded else BinaryValue.ofObject(emptyMap())
    } catch (err: IllegalArgumentException) {
        return null
    }
}
