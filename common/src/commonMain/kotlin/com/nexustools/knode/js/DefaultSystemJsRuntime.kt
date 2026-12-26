@file:OptIn(kotlin.time.ExperimentalTime::class)

package com.nexustools.knode.js

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import kotlin.math.truncate

internal object DefaultSystemJsRuntime {
    private const val MAX_SAFE_INTEGER = 9007199254740991.0
    private const val BASE64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private const val HEX_UPPER = "0123456789ABCDEF"
    private const val HEX_LOWER = "0123456789abcdef"

    private val SPACE_TABLE = arrayOf(
        "",
        " ",
        "  ",
        "   ",
        "    ",
        "     ",
        "      ",
        "       ",
        "        ",
        "         ",
        "          "
    )

    private val base64DecodeTable = IntArray(128) { -1 }.apply {
        for (i in BASE64_ALPHABET.indices) {
            this[BASE64_ALPHABET[i].code] = i
        }
    }

    fun jsonParse(text: Any?, reviver: ((key: String, value: Any?) -> Any?)? = null): Any? {
        val jsonText = coerceJsonInputString(text)
        val ktValue = SystemJsonParser.parse(jsonText)
        if (reviver == null) return ktValue
        val revived = reviveKotlin("", ktValue, reviver)
        return if (revived === Unit) null else revived
    }

    fun coerceJsonInputString(text: Any?): String = when (text) {
        is String -> text
        null -> "null"
        Unit -> "undefined"
        is Double -> if (text == 0.0) "0" else text.toString()
        is Float -> if (text == 0.0f) "0" else text.toString()
        else -> text.toString()
    }

    fun jsonStringify(value: Any?, replacer: Any? = null, space: Any? = null): String? {
        val normalizedSpace = normalizeSpace(space)
        var replacerFn: ((key: String, value: Any?) -> Any?)? = null
        var whitelist: Array<String>? = null
        when (replacer) {
            null, Unit -> Unit
            is Function2<*, *, *> -> {
                @Suppress("UNCHECKED_CAST")
                replacerFn = replacer as (String, Any?) -> Any?
            }
            is Iterable<*> -> whitelist = buildWhitelist(replacer)
            is Array<*> -> whitelist = buildWhitelist(replacer.asIterable())
        }
        val rootInput = unwrapJson(value)
        val initial = if (replacerFn != null) unwrapJson(replacerFn("", rootInput)) else rootInput
        if (isOmittedJsonValue(initial)) return null
        val out = StringBuilder(128)
        val seen = ArrayList<Any>(16)
        serializeNonOmitted(
            value = initial,
            replacer = replacerFn,
            whitelist = whitelist,
            indent = normalizedSpace,
            depth = 0,
            seen = seen,
            out = out
        )
        return out.toString()
    }

    private fun normalizeSpace(space: Any?): String? = when (space) {
        is String -> if (space.isEmpty()) null else if (space.length > 10) space.substring(0, 10) else space
        is Int -> if (space <= 0) null else SPACE_TABLE[minOf(space, 10)]
        is Long -> if (space <= 0L) null else SPACE_TABLE[minOf(space, 10L).toInt()]
        is Short -> if (space <= 0) null else SPACE_TABLE[minOf(space.toInt(), 10)]
        is Byte -> if (space <= 0) null else SPACE_TABLE[minOf(space.toInt(), 10)]
        is Double -> {
            if (!space.isFinite()) {
                if (space == Double.POSITIVE_INFINITY) SPACE_TABLE[10] else null
            } else {
                val n = truncate(space).toInt()
                if (n <= 0) null else SPACE_TABLE[minOf(n, 10)]
            }
        }
        is Float -> {
            if (!space.isFinite()) {
                if (space == Float.POSITIVE_INFINITY) SPACE_TABLE[10] else null
            } else {
                val n = truncate(space.toDouble()).toInt()
                if (n <= 0) null else SPACE_TABLE[minOf(n, 10)]
            }
        }
        else -> null
    }

    private fun buildWhitelist(items: Iterable<*>): Array<String> {
        val set = LinkedHashSet<String>()
        for (item in items) {
            when (item) {
                is String -> set.add(item)
                is Int, is Long, is Short, is Byte -> set.add(item.toString())
                is Double -> set.add(if (item == 0.0) "0" else item.toString())
                is Float -> set.add(if (item == 0.0f) "0" else item.toString())
            }
        }
        return set.toTypedArray()
    }

    fun structuredClone(value: Any?): Any? {
        val seen = ArrayList<ClonePair>()
        return cloneValue(value, seen)
    }

    fun atob(encoded: String): String {
        for (i in 0 until encoded.length) {
            if (encoded[i].code > 0xFF) {
                throw KNodeException(
                    message = "The string to be decoded contains characters outside of the Latin1 range.",
                    code = "ERR_INVALID_CHAR"
                )
            }
        }
        val cleaned = StringBuilder(encoded.length)
        for (i in 0 until encoded.length) {
            val ch = encoded[i]
            if (!isHtmlAsciiWhitespace(ch)) {
                cleaned.append(ch)
            }
        }
        var len = cleaned.length
        if (len % 4 == 0) {
            if (len > 0 && cleaned[len - 1] == '=') {
                len--
                if (len > 0 && cleaned[len - 1] == '=') {
                    len--
                }
            }
        }
        if (len % 4 == 1) {
            throw KNodeException(
                message = "The string to be decoded is not correctly encoded.",
                code = "ERR_INVALID_CHAR"
            )
        }
        val out = StringBuilder((len * 3) / 4)
        var buffer = 0
        var accumulatedBits = 0
        for (i in 0 until len) {
            val code = cleaned[i].code
            val sextet = if (code < 128) base64DecodeTable[code] else -1
            if (sextet < 0) {
                throw KNodeException(
                    message = "The string to be decoded is not correctly encoded.",
                    code = "ERR_INVALID_CHAR"
                )
            }
            buffer = (buffer shl 6) or sextet
            accumulatedBits += 6
            if (accumulatedBits >= 8) {
                accumulatedBits -= 8
                out.append(((buffer ushr accumulatedBits) and 0xFF).toChar())
            }
        }
        return out.toString()
    }

    fun btoa(data: String): String {
        val len = data.length
        for (i in 0 until len) {
            if (data[i].code > 0xFF) {
                throw KNodeException(
                    message = "The string to be encoded contains characters outside of the Latin1 range.",
                    code = "ERR_INVALID_CHAR"
                )
            }
        }
        val out = StringBuilder(((len + 2) / 3) * 4)
        var i = 0
        while (i + 3 <= len) {
            val b0 = data[i].code
            val b1 = data[i + 1].code
            val b2 = data[i + 2].code
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(BASE64_ALPHABET[(triple ushr 18) and 0x3F])
            out.append(BASE64_ALPHABET[(triple ushr 12) and 0x3F])
            out.append(BASE64_ALPHABET[(triple ushr 6) and 0x3F])
            out.append(BASE64_ALPHABET[triple and 0x3F])
            i += 3
        }
        when (len - i) {
            1 -> {
                val b0 = data[i].code
                out.append(BASE64_ALPHABET[(b0 ushr 2) and 0x3F])
                out.append(BASE64_ALPHABET[(b0 shl 4) and 0x3F])
                out.append("==")
            }
            2 -> {
                val b0 = data[i].code
                val b1 = data[i + 1].code
                val pair = (b0 shl 8) or b1
                out.append(BASE64_ALPHABET[(pair ushr 10) and 0x3F])
                out.append(BASE64_ALPHABET[(pair ushr 4) and 0x3F])
                out.append(BASE64_ALPHABET[(pair shl 2) and 0x3F])
                out.append('=')
            }
        }
        return out.toString()
    }

    fun encodeURI(uri: String): String =
        encodeWithSet(uri, preserveUriReserved = true)

    fun decodeURI(encodedURI: String): String =
        decodeWithSet(encodedURI, preserveUriReserved = true)

    fun encodeURIComponent(uriComponent: String): String =
        encodeWithSet(uriComponent, preserveUriReserved = false)

    fun decodeURIComponent(encodedURIComponent: String): String =
        decodeWithSet(encodedURIComponent, preserveUriReserved = false)

    fun parseInt(string: String, radix: Int = 0): Double {
        val len = string.length
        var i = 0
        while (i < len && isJsWhitespace(string[i])) {
            i++
        }
        var sign = 1.0
        if (i < len) {
            when (string[i]) {
                '-' -> {
                    sign = -1.0
                    i++
                }
                '+' -> i++
            }
        }
        var r = radix
        var stripPrefix = true
        if (r != 0) {
            if (r < 2 || r > 36) return Double.NaN
            if (r != 16) stripPrefix = false
        } else {
            r = 10
        }
        if (stripPrefix && i + 1 < len && string[i] == '0' && (string[i + 1] == 'x' || string[i + 1] == 'X')) {
            i += 2
            r = 16
        }
        var hasDigit = false
        var acc = 0.0
        while (i < len) {
            val d = digitValue(string[i], r)
            if (d < 0) break
            hasDigit = true
            acc = acc * r + d
            i++
        }
        if (!hasDigit) return Double.NaN
        return if (acc == 0.0 && sign < 0.0) -0.0 else sign * acc
    }

    fun parseFloat(string: String): Double {
        val len = string.length
        var i = 0
        while (i < len && isJsWhitespace(string[i])) {
            i++
        }
        if (i >= len) return Double.NaN

        val start = i
        if (string[i] == '+' || string[i] == '-') {
            i++
        }
        if (i < len && string.startsWith("Infinity", startIndex = i)) {
            return if (string[start] == '-') Double.NEGATIVE_INFINITY else Double.POSITIVE_INFINITY
        }

        val numStart = i
        var hasIntegerDigits = false
        while (i < len && string[i] in '0'..'9') {
            hasIntegerDigits = true
            i++
        }
        var hasFractionDigits = false
        if (i < len && string[i] == '.') {
            i++
            while (i < len && string[i] in '0'..'9') {
                hasFractionDigits = true
                i++
            }
        }
        if (!hasIntegerDigits && !hasFractionDigits) {
            return Double.NaN
        }
        if (i < len && (string[i] == 'e' || string[i] == 'E')) {
            val expMark = i
            var expIdx = i + 1
            if (expIdx < len && (string[expIdx] == '+' || string[expIdx] == '-')) {
                expIdx++
            }
            val expDigitStart = expIdx
            while (expIdx < len && string[expIdx] in '0'..'9') {
                expIdx++
            }
            if (expIdx > expDigitStart) {
                i = expIdx
            } else {
                i = expMark
            }
        }
        if (i <= numStart) return Double.NaN
        return string.substring(start, i).toDoubleOrNull() ?: Double.NaN
    }

    fun isNaN(number: Double): Boolean = number.isNaN()

    fun isFinite(number: Double): Boolean = number.isFinite()

    // ── Revivers ──

    private fun reviveKotlin(
        key: String,
        value: Any?,
        reviver: (key: String, value: Any?) -> Any?
    ): Any? {
        val current = when (value) {
            is MutableMap<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val map = value as MutableMap<String, Any?>
                val keys = map.keys.toList()
                for (k in keys) {
                    val v = reviveKotlin(k, map[k], reviver)
                    if (v === Unit) {
                        map.remove(k)
                    } else {
                        map[k] = v
                    }
                }
                map
            }
            is MutableList<*> -> {
                @Suppress("UNCHECKED_CAST")
                val list = value as MutableList<Any?>
                for (i in 0 until list.size) {
                    val v = reviveKotlin(i.toString(), list[i], reviver)
                    list[i] = if (v === Unit) null else v
                }
                list
            }
            else -> value
        }
        return reviver(key, current)
    }

    // ── Serializer ──

    private fun unwrapJson(value: Any?): Any? = when (value) {
        is Date -> value.toJSON()
        is URL -> value.toJSON()
        else -> value
    }

    private fun isOmittedJsonValue(value: Any?): Boolean =
        value === Unit || value is Function<*>

    private fun serializeNonOmitted(
        value: Any?,
        replacer: ((key: String, value: Any?) -> Any?)?,
        whitelist: Array<String>?,
        indent: String?,
        depth: Int,
        seen: MutableList<Any>,
        out: StringBuilder
    ) {
        val v = unwrapJson(value)
        when (v) {
            null -> out.append("null")
            is Boolean -> out.append(if (v) "true" else "false")
            is String -> appendJsonString(v, out)
            is Char -> appendJsonString(v.toString(), out)
            is Byte -> out.append(v.toInt())
            is Short -> out.append(v.toInt())
            is Int -> out.append(v)
            is Long -> out.append(v)
            is Float -> appendFloat(v, out)
            is Double -> appendDouble(v, out)
            is Map<*, *> -> serializeMap(v, replacer, whitelist, indent, depth, seen, out)
            is List<*> -> serializeList(v, replacer, whitelist, indent, depth, seen, out)
            is Iterable<*> -> serializeIterable(v, replacer, whitelist, indent, depth, seen, out)
            is Array<*> -> serializeArray(v, replacer, whitelist, indent, depth, seen, out)
            is RegExp,
            is URLSearchParams,
            is Headers,
            is Blob,
            is FormData,
            is Event,
            is EventTarget,
            is AbortController,
            is AbortSignal,
            is Performance,
            is TextEncoder,
            is TextDecoder,
            is JsError -> out.append("{}")
            else -> throw TypeError(
                message = "Do not know how to serialize value of type '${v::class.simpleName ?: "unknown"}' to JSON",
                code = "ERR_TYPE_ERROR"
            )
        }
    }

    private fun serializeMap(
        map: Map<*, *>,
        replacer: ((key: String, value: Any?) -> Any?)?,
        whitelist: Array<String>?,
        indent: String?,
        depth: Int,
        seen: MutableList<Any>,
        out: StringBuilder
    ) {
        enterCycleCheck(map, seen)
        try {
            val childDepth = depth + 1
            out.append('{')
            var first = true
            if (whitelist == null) {
                for ((rawKey, rawVal) in map.entries) {
                    val key = rawKey as? String ?: rawKey.toString()
                    var child = unwrapJson(rawVal)
                    if (replacer != null) {
                        child = unwrapJson(replacer(key, child))
                    }
                    if (isOmittedJsonValue(child)) continue
                    if (!first) {
                        out.append(',')
                    } else {
                        first = false
                    }
                    if (indent != null) {
                        out.append('\n')
                        appendIndent(indent, childDepth, out)
                    }
                    appendJsonString(key, out)
                    out.append(':')
                    if (indent != null) out.append(' ')
                    serializeNonOmitted(child, replacer, null, indent, childDepth, seen, out)
                }
            } else {
                for (key in whitelist) {
                    if (!map.containsKey(key)) continue
                    var child = unwrapJson(map[key])
                    if (replacer != null) {
                        child = unwrapJson(replacer(key, child))
                    }
                    if (isOmittedJsonValue(child)) continue
                    if (!first) {
                        out.append(',')
                    } else {
                        first = false
                    }
                    if (indent != null) {
                        out.append('\n')
                        appendIndent(indent, childDepth, out)
                    }
                    appendJsonString(key, out)
                    out.append(':')
                    if (indent != null) out.append(' ')
                    serializeNonOmitted(child, replacer, whitelist, indent, childDepth, seen, out)
                }
            }
            if (!first && indent != null) {
                out.append('\n')
                appendIndent(indent, depth, out)
            }
            out.append('}')
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }

    private fun serializeList(
        list: List<*>,
        replacer: ((key: String, value: Any?) -> Any?)?,
        whitelist: Array<String>?,
        indent: String?,
        depth: Int,
        seen: MutableList<Any>,
        out: StringBuilder
    ) {
        enterCycleCheck(list, seen)
        try {
            val size = list.size
            if (size == 0) {
                out.append("[]")
                return
            }
            val childDepth = depth + 1
            out.append('[')
            for (i in 0 until size) {
                if (i > 0) out.append(',')
                if (indent != null) {
                    out.append('\n')
                    appendIndent(indent, childDepth, out)
                }
                var elem = unwrapJson(list[i])
                if (replacer != null) {
                    elem = unwrapJson(replacer(i.toString(), elem))
                }
                if (isOmittedJsonValue(elem)) {
                    out.append("null")
                } else {
                    serializeNonOmitted(elem, replacer, whitelist, indent, childDepth, seen, out)
                }
            }
            if (indent != null) {
                out.append('\n')
                appendIndent(indent, depth, out)
            }
            out.append(']')
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }

    private fun serializeIterable(
        items: Iterable<*>,
        replacer: ((key: String, value: Any?) -> Any?)?,
        whitelist: Array<String>?,
        indent: String?,
        depth: Int,
        seen: MutableList<Any>,
        out: StringBuilder
    ) {
        enterCycleCheck(items as Any, seen)
        try {
            val childDepth = depth + 1
            out.append('[')
            var first = true
            var index = 0
            for (item in items) {
                if (!first) {
                    out.append(',')
                } else {
                    first = false
                }
                if (indent != null) {
                    out.append('\n')
                    appendIndent(indent, childDepth, out)
                }
                var elem = unwrapJson(item)
                if (replacer != null) {
                    elem = unwrapJson(replacer(index.toString(), elem))
                }
                if (isOmittedJsonValue(elem)) {
                    out.append("null")
                } else {
                    serializeNonOmitted(elem, replacer, whitelist, indent, childDepth, seen, out)
                }
                index++
            }
            if (!first && indent != null) {
                out.append('\n')
                appendIndent(indent, depth, out)
            }
            out.append(']')
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }

    private fun serializeArray(
        items: Array<*>,
        replacer: ((key: String, value: Any?) -> Any?)?,
        whitelist: Array<String>?,
        indent: String?,
        depth: Int,
        seen: MutableList<Any>,
        out: StringBuilder
    ) {
        enterCycleCheck(items, seen)
        try {
            if (items.isEmpty()) {
                out.append("[]")
                return
            }
            val childDepth = depth + 1
            out.append('[')
            for (i in items.indices) {
                if (i > 0) out.append(',')
                if (indent != null) {
                    out.append('\n')
                    appendIndent(indent, childDepth, out)
                }
                var elem = unwrapJson(items[i])
                if (replacer != null) {
                    elem = unwrapJson(replacer(i.toString(), elem))
                }
                if (isOmittedJsonValue(elem)) {
                    out.append("null")
                } else {
                    serializeNonOmitted(elem, replacer, whitelist, indent, childDepth, seen, out)
                }
            }
            if (indent != null) {
                out.append('\n')
                appendIndent(indent, depth, out)
            }
            out.append(']')
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }

    private fun appendIndent(indent: String, depth: Int, out: StringBuilder) {
        for (i in 0 until depth) {
            out.append(indent)
        }
    }

    private fun enterCycleCheck(target: Any, seen: MutableList<Any>) {
        for (i in 0 until seen.size) {
            if (seen[i] === target) {
                throw TypeError(
                    message = "Converting circular structure to JSON",
                    code = "ERR_JSON_CIRCULAR"
                )
            }
        }
        seen.add(target)
    }

    private fun appendDouble(value: Double, out: StringBuilder) {
        if (!value.isFinite()) {
            out.append("null")
            return
        }
        if (value == 0.0) {
            out.append('0')
            return
        }
        if (value >= -MAX_SAFE_INTEGER && value <= MAX_SAFE_INTEGER && truncate(value) == value) {
            out.append(value.toLong())
            return
        }
        out.append(value)
    }

    private fun appendFloat(value: Float, out: StringBuilder) {
        if (!value.isFinite()) {
            out.append("null")
            return
        }
        if (value == 0.0f) {
            out.append('0')
            return
        }
        val d = value.toDouble()
        if (d >= -16777216.0 && d <= 16777216.0 && truncate(d) == d) {
            out.append(value.toInt())
            return
        }
        out.append(value)
    }

    private fun appendJsonString(str: String, out: StringBuilder) {
        val escTable = SystemJsonTables.ASCII_ESCAPE
        out.append('"')
        val len = str.length
        var runStart = 0
        var i = 0
        while (i < len) {
            val ch = str[i]
            val code = ch.code
            if (code < 128) {
                val esc = escTable[code].toInt()
                if (esc != 0) {
                    if (i > runStart) out.append(str, runStart, i)
                    when (esc) {
                        SystemJsonTables.ESC_QUOTE -> out.append("\\\"")
                        SystemJsonTables.ESC_BACKSLASH -> out.append("\\\\")
                        SystemJsonTables.ESC_BS -> out.append("\\b")
                        SystemJsonTables.ESC_FF -> out.append("\\f")
                        SystemJsonTables.ESC_LF -> out.append("\\n")
                        SystemJsonTables.ESC_CR -> out.append("\\r")
                        SystemJsonTables.ESC_TAB -> out.append("\\t")
                        else -> appendUnicodeEscape(code, out)
                    }
                    runStart = i + 1
                }
                i++
            } else if (code in 0xD800..0xDFFF) {
                if (ch.isHighSurrogate() && i + 1 < len && str[i + 1].isLowSurrogate()) {
                    i += 2
                } else {
                    if (i > runStart) out.append(str, runStart, i)
                    appendUnicodeEscape(code, out)
                    runStart = i + 1
                    i++
                }
            } else {
                i++
            }
        }
        if (len > runStart) out.append(str, runStart, len)
        out.append('"')
    }

    private fun appendUnicodeEscape(code: Int, out: StringBuilder) {
        out.append("\\u")
        out.append(HEX_LOWER[(code ushr 12) and 0xF])
        out.append(HEX_LOWER[(code ushr 8) and 0xF])
        out.append(HEX_LOWER[(code ushr 4) and 0xF])
        out.append(HEX_LOWER[code and 0xF])
    }

    // ── structuredClone ──

    private class ClonePair(val src: Any, val cloned: Any)

    private fun cloneValue(value: Any?, seen: MutableList<ClonePair>): Any? {
        if (value == null || value === Unit) return value
        when (value) {
            is String, is Boolean, is Char,
            is Byte, is Short, is Int, is Long, is Float, is Double -> return value
            is ByteArray -> return value.copyOf()
            is IntArray -> return value.copyOf()
            is LongArray -> return value.copyOf()
            is DoubleArray -> return value.copyOf()
            is FloatArray -> return value.copyOf()
            is ShortArray -> return value.copyOf()
            is CharArray -> return value.copyOf()
            is BooleanArray -> return value.copyOf()
            is KNodeBuffer -> return KNodeBuffer.from(value)
            is Date -> return Date(value.getTime())
            is RegExp -> return RegExp(value.source, value.flags).also { it.lastIndex = value.lastIndex }
            is URL -> return URL(value.href)
            is URLSearchParams -> return URLSearchParams(value.entries())
            is Headers -> return Headers(value.entries())
            is Blob -> return value.slice(0L, value.size, value.type)
            is Function<*> -> throw KNodeException(
                message = "Function could not be cloned",
                code = "ERR_DATA_CLONE"
            )
        }
        for (i in 0 until seen.size) {
            if (seen[i].src === value) return seen[i].cloned
        }
        return when (value) {
            is List<*> -> {
                val out = ArrayList<Any?>(value.size)
                seen.add(ClonePair(value, out))
                for (elem in value) {
                    out.add(cloneValue(elem, seen))
                }
                out
            }
            is Set<*> -> {
                val out = LinkedHashSet<Any?>(value.size)
                seen.add(ClonePair(value, out))
                for (elem in value) {
                    out.add(cloneValue(elem, seen))
                }
                out
            }
            is Map<*, *> -> {
                val out = LinkedHashMap<Any?, Any?>(value.size)
                seen.add(ClonePair(value, out))
                for ((k, v) in value.entries) {
                    out[cloneValue(k, seen)] = cloneValue(v, seen)
                }
                out
            }
            is Array<*> -> {
                val out = arrayOfNulls<Any?>(value.size)
                seen.add(ClonePair(value, out))
                for (i in value.indices) {
                    out[i] = cloneValue(value[i], seen)
                }
                out
            }
            else -> throw KNodeException(
                message = "Object of type '${value::class.simpleName ?: "unknown"}' could not be cloned",
                code = "ERR_DATA_CLONE"
            )
        }
    }

    // ── URI Codecs ──

    private fun encodeWithSet(input: String, preserveUriReserved: Boolean): String {
        val len = input.length
        val out = StringBuilder(len)
        var i = 0
        while (i < len) {
            val ch = input[i]
            if (isUriUnescaped(ch) || (preserveUriReserved && isUriReservedOrHash(ch))) {
                out.append(ch)
                i++
                continue
            }
            val codePoint: Int
            if (ch.isHighSurrogate()) {
                if (i + 1 >= len || !input[i + 1].isLowSurrogate()) {
                    throw URIError("URI malformed")
                }
                val hi = ch.code
                val lo = input[i + 1].code
                codePoint = 0x10000 + (((hi - 0xD800) shl 10) or (lo - 0xDC00))
                i += 2
            } else if (ch.isLowSurrogate()) {
                throw URIError("URI malformed")
            } else {
                codePoint = ch.code
                i++
            }
            appendPercentEncodedUtf8(codePoint, out)
        }
        return out.toString()
    }

    private fun appendPercentEncodedUtf8(cp: Int, out: StringBuilder) {
        when {
            cp <= 0x7F -> appendPercentByte(cp, out)
            cp <= 0x7FF -> {
                appendPercentByte(0xC0 or (cp ushr 6), out)
                appendPercentByte(0x80 or (cp and 0x3F), out)
            }
            cp <= 0xFFFF -> {
                appendPercentByte(0xE0 or (cp ushr 12), out)
                appendPercentByte(0x80 or ((cp ushr 6) and 0x3F), out)
                appendPercentByte(0x80 or (cp and 0x3F), out)
            }
            else -> {
                appendPercentByte(0xF0 or (cp ushr 18), out)
                appendPercentByte(0x80 or ((cp ushr 12) and 0x3F), out)
                appendPercentByte(0x80 or ((cp ushr 6) and 0x3F), out)
                appendPercentByte(0x80 or (cp and 0x3F), out)
            }
        }
    }

    private fun appendPercentByte(b: Int, out: StringBuilder) {
        out.append('%')
        out.append(HEX_UPPER[(b ushr 4) and 0xF])
        out.append(HEX_UPPER[b and 0xF])
    }

    private fun decodeWithSet(input: String, preserveUriReserved: Boolean): String {
        val len = input.length
        val out = StringBuilder(len)
        var i = 0
        while (i < len) {
            val ch = input[i]
            if (ch != '%') {
                out.append(ch)
                i++
                continue
            }
            val start = i
            val b0 = readPercentByte(input, i)
            i += 3
            if ((b0 and 0x80) == 0) {
                val decoded = b0.toChar()
                if (preserveUriReserved && isUriReservedOrHash(decoded)) {
                    out.append(input, start, start + 3)
                } else {
                    out.append(decoded)
                }
                continue
            }
            val totalBytes = when {
                (b0 and 0xE0) == 0xC0 -> 2
                (b0 and 0xF0) == 0xE0 -> 3
                (b0 and 0xF8) == 0xF0 -> 4
                else -> throw URIError("URI malformed")
            }
            var cp = when (totalBytes) {
                2 -> b0 and 0x1F
                3 -> b0 and 0x0F
                else -> b0 and 0x07
            }
            for (k in 1 until totalBytes) {
                if (i >= len || input[i] != '%') {
                    throw URIError("URI malformed")
                }
                val cont = readPercentByte(input, i)
                i += 3
                if ((cont and 0xC0) != 0x80) {
                    throw URIError("URI malformed")
                }
                cp = (cp shl 6) or (cont and 0x3F)
            }
            val minCp = when (totalBytes) {
                2 -> 0x80
                3 -> 0x800
                else -> 0x10000
            }
            if (cp < minCp || cp > 0x10FFFF || (cp in 0xD800..0xDFFF)) {
                throw URIError("URI malformed")
            }
            if (cp <= 0xFFFF) {
                out.append(cp.toChar())
            } else {
                val adj = cp - 0x10000
                out.append((0xD800 + (adj ushr 10)).toChar())
                out.append((0xDC00 + (adj and 0x3FF)).toChar())
            }
        }
        return out.toString()
    }

    private fun readPercentByte(input: String, percentPos: Int): Int {
        if (percentPos + 2 >= input.length) {
            throw URIError("URI malformed")
        }
        val hi = hexDigit(input[percentPos + 1])
        val lo = hexDigit(input[percentPos + 2])
        if (hi < 0 || lo < 0) {
            throw URIError("URI malformed")
        }
        return (hi shl 4) or lo
    }

    private fun isUriUnescaped(ch: Char): Boolean = when (ch) {
        in 'A'..'Z',
        in 'a'..'z',
        in '0'..'9',
        '-', '_', '.', '!', '~', '*', '\'', '(', ')' -> true
        else -> false
    }

    private fun isUriReservedOrHash(ch: Char): Boolean = when (ch) {
        ';', '/', '?', ':', '@', '&', '=', '+', '$', ',', '#' -> true
        else -> false
    }

    private fun isHtmlAsciiWhitespace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\u000C'

    private fun isJsWhitespace(ch: Char): Boolean =
        ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r' || ch == '\u000B' ||
            ch == '\u000C' || ch == '\u00A0' || ch == '\uFEFF' || ch == '\u2028' || ch == '\u2029' ||
            ch.isWhitespace()

    private fun hexDigit(ch: Char): Int = when (ch) {
        in '0'..'9' -> ch.code - '0'.code
        in 'a'..'f' -> ch.code - 'a'.code + 10
        in 'A'..'F' -> ch.code - 'A'.code + 10
        else -> -1
    }

    private fun digitValue(ch: Char, radix: Int): Int {
        val v = when (ch) {
            in '0'..'9' -> ch.code - '0'.code
            in 'a'..'z' -> ch.code - 'a'.code + 10
            in 'A'..'Z' -> ch.code - 'A'.code + 10
            else -> -1
        }
        return if (v in 0 until radix) v else -1
    }
}
