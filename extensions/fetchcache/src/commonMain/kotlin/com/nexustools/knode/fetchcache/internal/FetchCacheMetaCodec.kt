package com.nexustools.knode.fetchcache.internal

import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.fetchcache.FetchCacheEntry

internal object FetchCacheMetaCodec {
    fun encode(entry: FetchCacheEntry): String {
        val sb = StringBuilder(256)
        sb.append('{')
        appendField(sb, "primaryKey", entry.primaryKey, first = true)
        appendField(sb, "variantKey", entry.variantKey)
        appendField(sb, "method", entry.method)
        appendField(sb, "url", entry.url)
        appendField(sb, "finalUrl", entry.finalUrl)
        appendBoolField(sb, "redirected", entry.redirected)
        appendLongField(sb, "status", entry.status.toLong())
        appendField(sb, "statusText", entry.statusText)
        appendMapField(sb, "headers", entry.headers)
        appendMapField(sb, "varyHeaders", entry.varyHeaders)
        appendLongField(sb, "requestSentAtMs", entry.requestSentAtMs)
        appendLongField(sb, "responseReceivedAtMs", entry.responseReceivedAtMs)
        appendLongField(sb, "storedAtMs", entry.storedAtMs)
        appendLongField(sb, "lastAccessedAtMs", entry.lastAccessedAtMs)
        appendLongField(sb, "bodySizeBytes", entry.bodySizeBytes)
        sb.append('}')
        return sb.toString()
    }

    fun decode(json: String): FetchCacheEntry {
        val parser = JsonReader(json)
        val obj = parser.readObject()
        parser.expectEnd()

        return FetchCacheEntry(
            primaryKey = reqString(obj, "primaryKey"),
            variantKey = reqString(obj, "variantKey"),
            method = reqString(obj, "method"),
            url = reqString(obj, "url"),
            finalUrl = (obj["finalUrl"] as? String) ?: reqString(obj, "url"),
            redirected = (obj["redirected"] as? Boolean) ?: false,
            status = reqLong(obj, "status").toInt(),
            statusText = reqString(obj, "statusText"),
            headers = reqStringMap(obj, "headers"),
            varyHeaders = reqStringMap(obj, "varyHeaders"),
            requestSentAtMs = reqLong(obj, "requestSentAtMs"),
            responseReceivedAtMs = reqLong(obj, "responseReceivedAtMs"),
            storedAtMs = reqLong(obj, "storedAtMs"),
            lastAccessedAtMs = reqLong(obj, "lastAccessedAtMs"),
            bodySizeBytes = reqLong(obj, "bodySizeBytes")
        )
    }

    private fun reqString(obj: Map<String, Any?>, key: String): String {
        val v = obj[key]
        if (v !is String) {
            throw KNodeException("Corrupt cache metadata: missing or invalid string field '$key'", code = "ERR_CACHE_CORRUPT_META")
        }
        return v
    }

    private fun reqLong(obj: Map<String, Any?>, key: String): Long {
        val v = obj[key]
        if (v !is Long) {
            throw KNodeException("Corrupt cache metadata: missing or invalid integer field '$key'", code = "ERR_CACHE_CORRUPT_META")
        }
        return v
    }

    private fun reqStringMap(obj: Map<String, Any?>, key: String): Map<String, String> {
        val raw = obj[key]
        if (raw !is Map<*, *>) {
            throw KNodeException("Corrupt cache metadata: missing or invalid map field '$key'", code = "ERR_CACHE_CORRUPT_META")
        }
        val out = LinkedHashMap<String, String>(raw.size)
        for ((k, v) in raw) {
            if (k !is String || v !is String) {
                throw KNodeException("Corrupt cache metadata: non-string entry in '$key'", code = "ERR_CACHE_CORRUPT_META")
            }
            out[k] = v
        }
        return out
    }

    private fun appendField(sb: StringBuilder, name: String, value: String, first: Boolean = false) {
        if (!first) sb.append(',')
        appendQuoted(sb, name)
        sb.append(':')
        appendQuoted(sb, value)
    }

    private fun appendLongField(sb: StringBuilder, name: String, value: Long) {
        sb.append(',')
        appendQuoted(sb, name)
        sb.append(':')
        sb.append(value)
    }

    private fun appendBoolField(sb: StringBuilder, name: String, value: Boolean) {
        sb.append(',')
        appendQuoted(sb, name)
        sb.append(':')
        sb.append(if (value) "true" else "false")
    }

    private fun appendMapField(sb: StringBuilder, name: String, map: Map<String, String>) {
        sb.append(',')
        appendQuoted(sb, name)
        sb.append(":{")
        var firstEntry = true
        for ((k, v) in map) {
            if (!firstEntry) sb.append(',')
            firstEntry = false
            appendQuoted(sb, k)
            sb.append(':')
            appendQuoted(sb, v)
        }
        sb.append('}')
    }

    private fun appendQuoted(sb: StringBuilder, text: String) {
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
                    val code = ch.code
                    if (code < 0x20) {
                        sb.append("\\u")
                        val hex = code.toString(16).padStart(4, '0')
                        sb.append(hex)
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class JsonReader(private val input: String) {
        private var pos = 0

        fun readObject(): Map<String, Any?> {
            skipWhitespace()
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                val key = readString()
                skipWhitespace()
                expect(':')
                skipWhitespace()
                val value = readValue()
                map[key] = value
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> fail("Expected ',' or '}' in JSON object at position $pos")
                }
            }
        }

        fun expectEnd() {
            skipWhitespace()
            if (pos != input.length) {
                fail("Trailing characters at position $pos")
            }
        }

        private fun readValue(): Any? {
            skipWhitespace()
            return when (val ch = peek()) {
                '"' -> readString()
                '{' -> readObject()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readLong()
                else -> fail("Unexpected JSON token '$ch' at position $pos")
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                if (ch == '"') return sb.toString()
                if (ch == '\\') {
                    if (pos >= input.length) fail("Unterminated escape in JSON string")
                    when (val esc = input[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > input.length) fail("Incomplete unicode escape at position $pos")
                            val hex = input.substring(pos, pos + 4)
                            pos += 4
                            val code = hex.toIntOrNull(16)
                                ?: fail("Invalid unicode escape '\\u$hex'")
                            sb.append(code.toChar())
                        }
                        else -> fail("Invalid JSON escape '\\$esc'")
                    }
                } else {
                    sb.append(ch)
                }
            }
            fail("Unterminated JSON string")
        }

        private fun readLong(): Long {
            val start = pos
            if (input[pos] == '-') pos++
            if (pos >= input.length || input[pos] !in '0'..'9') {
                fail("Invalid number at position $start")
            }
            while (pos < input.length && input[pos] in '0'..'9') {
                pos++
            }
            val token = input.substring(start, pos)
            return token.toLongOrNull() ?: fail("Invalid integer '$token'")
        }

        private fun <T> readLiteral(expected: String, result: T): T {
            if (!input.startsWith(expected, pos)) {
                fail("Expected '$expected' at position $pos")
            }
            pos += expected.length
            return result
        }

        private fun skipWhitespace() {
            while (pos < input.length && input[pos].isWhitespace()) {
                pos++
            }
        }

        private fun peek(): Char {
            if (pos >= input.length) fail("Unexpected end of JSON at position $pos")
            return input[pos]
        }

        private fun expect(expected: Char) {
            val actual = peek()
            if (actual != expected) {
                fail("Expected '$expected' but got '$actual' at position $pos")
            }
            pos++
        }

        private fun fail(message: String): Nothing {
            throw KNodeException("Corrupt cache metadata JSON: $message", code = "ERR_CACHE_CORRUPT_META")
        }
    }
}
