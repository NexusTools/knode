package com.nexustools.knode.socketio.common

/**
 * Pure-Kotlin strict RFC 8259 JSON parser and serializer used by Engine.IO and Socket.IO codecs.
 */
object SioJson {
    fun parse(json: String): Any? {
        val reader = Reader(json)
        reader.skipWhitespace()
        val value = reader.readValue()
        reader.skipWhitespace()
        if (!reader.isAtEnd()) {
            throw SioException(
                message = "Unexpected trailing content in JSON at index ${reader.pos}",
                code = "ERR_SOCKETIO_INVALID_JSON"
            )
        }
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(json: String): Map<String, Any?> {
        val parsed = parse(json)
        if (parsed !is Map<*, *>) {
            throw SioException(
                message = "Expected JSON object, got ${parsed?.let { it::class.simpleName } ?: "null"}",
                code = "ERR_SOCKETIO_INVALID_JSON"
            )
        }
        return parsed as Map<String, Any?>
    }

    @Suppress("UNCHECKED_CAST")
    fun parseArray(json: String): List<Any?> {
        val parsed = parse(json)
        if (parsed !is List<*>) {
            throw SioException(
                message = "Expected JSON array, got ${parsed?.let { it::class.simpleName } ?: "null"}",
                code = "ERR_SOCKETIO_INVALID_JSON"
            )
        }
        return parsed as List<Any?>
    }

    fun stringify(value: Any?): String {
        val sb = StringBuilder()
        writeValue(value, sb)
        return sb.toString()
    }

    fun stringifyObject(map: Map<String, Any?>): String {
        val sb = StringBuilder()
        writeObject(map, sb)
        return sb.toString()
    }

    fun stringifyArray(list: List<Any?>): String {
        val sb = StringBuilder()
        writeArray(list, sb)
        return sb.toString()
    }

    private fun writeValue(value: Any?, sb: StringBuilder) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Byte, is Short, is Int, is Long -> sb.append(value.toString())
            is Float -> {
                if (!value.isFinite()) sb.append("null") else sb.append(value.toString())
            }
            is Double -> {
                if (!value.isFinite()) {
                    sb.append("null")
                } else {
                    val asLong = value.toLong()
                    if (asLong.toDouble() == value && value in -9007199254740991.0..9007199254740991.0) {
                        sb.append(asLong.toString())
                    } else {
                        sb.append(value.toString())
                    }
                }
            }
            is String -> writeString(value, sb)
            is List<*> -> writeArray(value, sb)
            is Array<*> -> writeArray(value.asList(), sb)
            is Map<*, *> -> writeObject(value, sb)
            else -> writeString(value.toString(), sb)
        }
    }

    private fun writeObject(map: Map<*, *>, sb: StringBuilder) {
        sb.append('{')
        var first = true
        for ((k, v) in map) {
            if (!first) sb.append(',')
            first = false
            writeString(k?.toString() ?: "null", sb)
            sb.append(':')
            writeValue(v, sb)
        }
        sb.append('}')
    }

    private fun writeArray(list: List<*>, sb: StringBuilder) {
        sb.append('[')
        for (i in list.indices) {
            if (i > 0) sb.append(',')
            writeValue(list[i], sb)
        }
        sb.append(']')
    }

    private fun writeString(text: String, sb: StringBuilder) {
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
                        sb.append("\\u")
                        val hex = ch.code.toString(16).padStart(4, '0')
                        sb.append(hex)
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class Reader(private val text: String) {
        var pos: Int = 0
            private set

        fun isAtEnd(): Boolean = pos >= text.length

        fun skipWhitespace() {
            while (pos < text.length) {
                val c = text[pos]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++
                } else {
                    break
                }
            }
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (pos >= text.length) {
                throw SioException("Unexpected end of JSON input", code = "ERR_SOCKETIO_INVALID_JSON")
            }
            return when (val ch = text[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw SioException(
                    message = "Unexpected JSON token '$ch' at index $pos",
                    code = "ERR_SOCKETIO_INVALID_JSON"
                )
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val out = LinkedHashMap<String, Any?>()
            if (pos < text.length && text[pos] == '}') {
                pos++
                return out
            }
            while (true) {
                skipWhitespace()
                if (pos >= text.length || text[pos] != '"') {
                    throw SioException("Expected JSON object key at index $pos", code = "ERR_SOCKETIO_INVALID_JSON")
                }
                val key = readString()
                skipWhitespace()
                if (pos >= text.length || text[pos] != ':') {
                    throw SioException("Expected ':' after JSON key at index $pos", code = "ERR_SOCKETIO_INVALID_JSON")
                }
                pos++
                val value = readValue()
                out[key] = value
                skipWhitespace()
                if (pos >= text.length) {
                    throw SioException("Unterminated JSON object", code = "ERR_SOCKETIO_INVALID_JSON")
                }
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return out
                    }
                    else -> throw SioException(
                        "Expected ',' or '}' in JSON object at index $pos",
                        code = "ERR_SOCKETIO_INVALID_JSON"
                    )
                }
            }
        }

        private fun readArray(): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val out = ArrayList<Any?>()
            if (pos < text.length && text[pos] == ']') {
                pos++
                return out
            }
            while (true) {
                out.add(readValue())
                skipWhitespace()
                if (pos >= text.length) {
                    throw SioException("Unterminated JSON array", code = "ERR_SOCKETIO_INVALID_JSON")
                }
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return out
                    }
                    else -> throw SioException(
                        "Expected ',' or ']' in JSON array at index $pos",
                        code = "ERR_SOCKETIO_INVALID_JSON"
                    )
                }
            }
        }

        private fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < text.length) {
                val ch = text[pos++]
                when {
                    ch == '"' -> return sb.toString()
                    ch == '\\' -> {
                        if (pos >= text.length) {
                            throw SioException("Unterminated JSON escape sequence", code = "ERR_SOCKETIO_INVALID_JSON")
                        }
                        val esc = text[pos++]
                        when (esc) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) {
                                    throw SioException("Invalid \\u escape at index $pos", code = "ERR_SOCKETIO_INVALID_JSON")
                                }
                                val hex = text.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw SioException("Invalid hex '\\u$hex' in JSON", code = "ERR_SOCKETIO_INVALID_JSON")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw SioException("Unknown JSON escape '\\$esc'", code = "ERR_SOCKETIO_INVALID_JSON")
                        }
                    }
                    ch.code < 0x20 -> {
                        throw SioException("Unescaped control char in JSON string at index ${pos - 1}", code = "ERR_SOCKETIO_INVALID_JSON")
                    }
                    else -> sb.append(ch)
                }
            }
            throw SioException("Unterminated JSON string", code = "ERR_SOCKETIO_INVALID_JSON")
        }

        private fun readNumber(): Number {
            val start = pos
            if (text[pos] == '-') pos++
            if (pos >= text.length) {
                throw SioException("Invalid JSON number at index $start", code = "ERR_SOCKETIO_INVALID_JSON")
            }
            if (text[pos] == '0') {
                pos++
            } else if (text[pos] in '1'..'9') {
                while (pos < text.length && text[pos] in '0'..'9') pos++
            } else {
                throw SioException("Invalid JSON number at index $start", code = "ERR_SOCKETIO_INVALID_JSON")
            }

            var isFloat = false
            if (pos < text.length && text[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= text.length || text[pos] !in '0'..'9') {
                    throw SioException("Invalid fraction in JSON number at index $start", code = "ERR_SOCKETIO_INVALID_JSON")
                }
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }
            if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
                if (pos >= text.length || text[pos] !in '0'..'9') {
                    throw SioException("Invalid exponent in JSON number at index $start", code = "ERR_SOCKETIO_INVALID_JSON")
                }
                while (pos < text.length && text[pos] in '0'..'9') pos++
            }

            val raw = text.substring(start, pos)
            return if (isFloat) {
                raw.toDoubleOrNull()
                    ?: throw SioException("Invalid float '$raw' in JSON", code = "ERR_SOCKETIO_INVALID_JSON")
            } else {
                raw.toLongOrNull()
                    ?: raw.toDoubleOrNull()
                    ?: throw SioException("Invalid integer '$raw' in JSON", code = "ERR_SOCKETIO_INVALID_JSON")
            }
        }

        private fun <T> readLiteral(expected: String, result: T): T {
            if (!text.startsWith(expected, pos)) {
                throw SioException("Invalid JSON literal at index $pos", code = "ERR_SOCKETIO_INVALID_JSON")
            }
            pos += expected.length
            return result
        }
    }
}
