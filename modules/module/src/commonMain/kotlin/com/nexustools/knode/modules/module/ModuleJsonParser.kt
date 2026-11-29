package com.nexustools.knode.modules.module

import com.nexustools.knode.exception.KNodeException

/**
 * Pure-Kotlin JSON parser used for `package.json` metadata and JSON module loading
 * without external dependencies.
 */
object ModuleJsonParser {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.readValue()
        parser.skipWhitespace()
        if (!parser.isEof()) {
            throw KNodeException(
                message = "Unexpected trailing characters in JSON at index ${parser.pos}",
                code = "ERR_INVALID_PACKAGE_CONFIG"
            )
        }
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String): Map<String, Any?> {
        val value = parse(text)
        return value as? Map<String, Any?>
            ?: throw KNodeException(
                message = "Expected JSON object at root of package.json",
                code = "ERR_INVALID_PACKAGE_CONFIG"
            )
    }

    private class Parser(private val src: String) {
        var pos: Int = 0

        fun isEof(): Boolean = pos >= src.length

        fun skipWhitespace() {
            while (pos < src.length) {
                val c = src[pos]
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                    pos++
                } else {
                    break
                }
            }
        }

        fun readValue(): Any? {
            skipWhitespace()
            if (isEof()) fail("Unexpected end of JSON input")
            return when (val ch = src[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> fail("Unexpected character '$ch' in JSON")
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val map = linkedMapOf<String, Any?>()
            if (!isEof() && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (isEof() || src[pos] != '"') fail("Expected string key in JSON object")
                val key = readString()
                skipWhitespace()
                if (isEof() || src[pos] != ':') fail("Expected ':' after key '$key' in JSON object")
                pos++
                val value = readValue()
                map[key] = value
                skipWhitespace()
                if (isEof()) fail("Unterminated JSON object")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> fail("Expected ',' or '}' in JSON object")
                }
            }
        }

        private fun readArray(): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val list = mutableListOf<Any?>()
            if (!isEof() && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(readValue())
                skipWhitespace()
                if (isEof()) fail("Unterminated JSON array")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> fail("Expected ',' or ']' in JSON array")
                }
            }
        }

        private fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < src.length) {
                val ch = src[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) fail("Unterminated escape in JSON string")
                        when (val esc = src[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) fail("Incomplete \\u escape in JSON string")
                                val code = src.substring(pos, pos + 4).toIntOrNull(16)
                                    ?: fail("Invalid \\u hex escape in JSON string")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> fail("Invalid JSON escape '\\$esc'")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) fail("Unescaped control character in JSON string")
                        sb.append(ch)
                    }
                }
            }
            fail("Unterminated JSON string")
        }

        private fun readLiteral(expected: String, value: Any?): Any? {
            if (!src.startsWith(expected, pos)) {
                fail("Invalid JSON token starting at '$pos'")
            }
            pos += expected.length
            return value
        }

        private fun readNumber(): Number {
            val start = pos
            if (src[pos] == '-') pos++
            var isFloat = false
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
            return if (isFloat) {
                token.toDoubleOrNull() ?: fail("Invalid JSON number '$token'")
            } else {
                val l = token.toLongOrNull() ?: fail("Invalid JSON number '$token'")
                if (l in Int.MIN_VALUE..Int.MAX_VALUE) l.toInt() else l
            }
        }

        private fun fail(msg: String): Nothing {
            throw KNodeException(message = "$msg at index $pos", code = "ERR_INVALID_PACKAGE_CONFIG")
        }
    }
}
