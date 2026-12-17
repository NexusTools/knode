package com.nexustools.knode.modules.childprocess

import com.nexustools.knode.exception.KNodeException

internal object ChildProcessIpcCodec {
    fun encodeLine(message: Any?): ByteArray {
        val sb = StringBuilder()
        writeJsonValue(sb, message)
        sb.append('\n')
        return sb.toString().encodeToByteArray()
    }

    fun decodeLine(line: String): Any? {
        val parser = JsonParser(line)
        val value = parser.parseValue()
        parser.skipWhitespace()
        if (!parser.isAtEnd()) {
            throw KNodeException("Unexpected trailing characters in IPC JSON payload", code = "ERR_IPC_PROTOCOL")
        }
        return value
    }

    private fun writeJsonValue(sb: StringBuilder, value: Any?) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Long -> sb.append(value)
            is Number -> {
                val d = value.toDouble()
                if (!d.isFinite()) throw KNodeException("Non-finite number in IPC payload", code = "ERR_INVALID_ARG_TYPE")
                val asLong = d.toLong()
                if (asLong.toDouble() == d && d in -9007199254740991.0..9007199254740991.0) {
                    sb.append(asLong)
                } else {
                    sb.append(d)
                }
            }
            is String -> writeJsonString(sb, value)
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeJsonValue(sb, item)
                }
                sb.append(']')
            }
            is Array<*> -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    writeJsonValue(sb, value[i])
                }
                sb.append(']')
            }
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    writeJsonString(sb, k?.toString() ?: "null")
                    sb.append(':')
                    writeJsonValue(sb, v)
                }
                sb.append('}')
            }
            else -> throw KNodeException(
                "Unsupported IPC message payload type: ${value::class.simpleName}",
                code = "ERR_INVALID_ARG_TYPE"
            )
        }
    }

    private fun writeJsonString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        val hex = ch.code.toString(16).padStart(4, '0')
                        sb.append("\\u").append(hex)
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class JsonParser(private val src: String) {
        private var pos = 0

        fun isAtEnd(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length && src[pos].isWhitespace()) {
                pos++
            }
        }

        fun parseValue(): Any? {
            skipWhitespace()
            if (isAtEnd()) throw KNodeException("Empty IPC JSON payload", code = "ERR_IPC_PROTOCOL")
            return when (val ch = src[pos]) {
                'n' -> parseLiteral("null", null)
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                '"' -> parseString()
                '[' -> parseArray()
                '{' -> parseObject()
                '-', in '0'..'9' -> parseNumber()
                else -> throw KNodeException("Invalid JSON token '$ch' at $pos", code = "ERR_IPC_PROTOCOL")
            }
        }

        private fun <T> parseLiteral(expected: String, value: T): T {
            if (!src.startsWith(expected, pos)) {
                throw KNodeException("Expected '$expected' at $pos", code = "ERR_IPC_PROTOCOL")
            }
            pos += expected.length
            return value
        }

        private fun parseString(): String {
            pos++ // skip opening quote
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw KNodeException("Unterminated escape in JSON string", code = "ERR_IPC_PROTOCOL")
                        when (val esc = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw KNodeException("Invalid unicode escape", code = "ERR_IPC_PROTOCOL")
                                val code = src.substring(pos, pos + 4).toIntOrNull(16)
                                    ?: throw KNodeException("Invalid unicode escape hex", code = "ERR_IPC_PROTOCOL")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw KNodeException("Unsupported JSON escape '\\$esc'", code = "ERR_IPC_PROTOCOL")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw KNodeException("Unterminated JSON string", code = "ERR_IPC_PROTOCOL")
        }

        private fun parseArray(): List<Any?> {
            pos++ // skip '['
            val items = ArrayList<Any?>()
            skipWhitespace()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return items
            }
            while (true) {
                items.add(parseValue())
                skipWhitespace()
                if (pos >= src.length) throw KNodeException("Unterminated JSON array", code = "ERR_IPC_PROTOCOL")
                when (src[pos++]) {
                    ',' -> continue
                    ']' -> return items
                    else -> throw KNodeException("Expected ',' or ']' in JSON array at ${pos - 1}", code = "ERR_IPC_PROTOCOL")
                }
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // skip '{'
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (pos >= src.length || src[pos] != '"') {
                    throw KNodeException("Expected JSON object key at $pos", code = "ERR_IPC_PROTOCOL")
                }
                val key = parseString()
                skipWhitespace()
                if (pos >= src.length || src[pos++] != ':') {
                    throw KNodeException("Expected ':' after JSON key at $pos", code = "ERR_IPC_PROTOCOL")
                }
                map[key] = parseValue()
                skipWhitespace()
                if (pos >= src.length) throw KNodeException("Unterminated JSON object", code = "ERR_IPC_PROTOCOL")
                when (src[pos++]) {
                    ',' -> continue
                    '}' -> return map
                    else -> throw KNodeException("Expected ',' or '}' in JSON object at ${pos - 1}", code = "ERR_IPC_PROTOCOL")
                }
            }
        }

        private fun parseNumber(): Number {
            val start = pos
            var isFloat = false
            if (src[pos] == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val token = src.substring(start, pos)
            if (isFloat) {
                return token.toDoubleOrNull()
                    ?: throw KNodeException("Invalid JSON number '$token'", code = "ERR_IPC_PROTOCOL")
            }
            val longVal = token.toLongOrNull()
                ?: throw KNodeException("Invalid JSON integer '$token'", code = "ERR_IPC_PROTOCOL")
            return if (longVal in Int.MIN_VALUE..Int.MAX_VALUE) longVal.toInt() else longVal
        }
    }
}
