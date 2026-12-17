package com.nexustools.knode.web

import com.nexustools.knode.api.KNodeTextDecoder
import com.nexustools.knode.api.KNodeTextEncoder
import com.nexustools.knode.api.KNodeUtilModule
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.model.KNodeUtilInspectOptions

/**
 * Browser `node:util` implementation delegating `TextEncoder`/`TextDecoder` 1:1 to [WebUtilTextCodec].
 */
class WebUtilModule : KNodeUtilModule {
    override fun format(format: String, vararg args: Any?): String {
        val sb = StringBuilder()
        var argIdx = 0
        var i = 0
        while (i < format.length) {
            val ch = format[i]
            if (ch == '%' && i + 1 < format.length) {
                val spec = format[i + 1]
                when (spec) {
                    '%' -> { sb.append('%'); i += 2; continue }
                    's' -> if (argIdx < args.size) { sb.append(args[argIdx++]); i += 2; continue }
                    'd', 'i' -> if (argIdx < args.size) {
                        val v = args[argIdx++]
                        sb.append((v as? Number)?.toLong()?.toString() ?: v.toString())
                        i += 2; continue
                    }
                    'f' -> if (argIdx < args.size) {
                        val v = args[argIdx++]
                        sb.append((v as? Number)?.toDouble()?.toString() ?: v.toString())
                        i += 2; continue
                    }
                    'j' -> if (argIdx < args.size) {
                        sb.append(toSafeJson(args[argIdx++]))
                        i += 2; continue
                    }
                    'o', 'O' -> if (argIdx < args.size) {
                        sb.append(inspect(args[argIdx++]))
                        i += 2; continue
                    }
                }
            }
            sb.append(ch)
            i++
        }
        while (argIdx < args.size) {
            sb.append(' ').append(inspect(args[argIdx++]))
        }
        return sb.toString()
    }

    override fun inspect(value: Any?, options: KNodeUtilInspectOptions): String =
        inspectInternal(
            value = value,
            depth = options.depth ?: Int.MAX_VALUE,
            options = options,
            ancestors = mutableListOf(),
            refIds = mutableListOf()
        )

    override fun isDeepStrictEqual(val1: Any?, val2: Any?): Boolean =
        deepEquals(val1, val2, mutableListOf())

    override fun getSystemErrorName(err: Int): String =
        systemErrors[err]?.first ?: "ERR_$err"

    override fun getSystemErrorMap(): Map<Int, Pair<String, String>> = systemErrors

    override fun createTextDecoder(label: String, fatal: Boolean, ignoreBOM: Boolean): KNodeTextDecoder =
        WebUtilTextCodec.createTextDecoder(label, fatal, ignoreBOM)

    override fun createTextEncoder(): KNodeTextEncoder =
        WebUtilTextCodec.createTextEncoder()

    override fun stripVTControlCharacters(str: String): String =
        str.replace(ANSI_VT_REGEX, "")

    private fun inspectInternal(
        value: Any?,
        depth: Int,
        options: KNodeUtilInspectOptions,
        ancestors: MutableList<Any>,
        refIds: MutableList<Pair<Any, Int>>
    ): String = when (value) {
        null -> "null"
        is String -> {
            val clipped = if (value.length > options.maxStringLength) {
                value.substring(0, options.maxStringLength) + "... ${value.length - options.maxStringLength} more characters"
            } else {
                value
            }
            "'$clipped'"
        }
        is KNodeBuffer -> "<Buffer ${value.toString(KNodeBufferEncoding.HEX)}>"
        is List<*> -> {
            if (ancestors.any { it === value }) {
                "[Circular *${refIdFor(value, refIds)}]"
            } else if (depth < 0) {
                "[Array]"
            } else {
                ancestors.add(value)
                try {
                    val items = value.take(options.maxArrayLength).joinToString(", ") {
                        inspectInternal(it, depth - 1, options, ancestors, refIds)
                    }
                    "[ $items ]"
                } finally {
                    ancestors.removeAt(ancestors.size - 1)
                }
            }
        }
        is Map<*, *> -> {
            if (ancestors.any { it === value }) {
                "[Circular *${refIdFor(value, refIds)}]"
            } else if (depth < 0) {
                "[Object]"
            } else {
                ancestors.add(value)
                try {
                    val entries = if (options.sorted) {
                        value.entries.sortedBy { it.key.toString() }
                    } else {
                        value.entries.toList()
                    }
                    val body = entries.joinToString(", ") {
                        "${it.key}: ${inspectInternal(it.value, depth - 1, options, ancestors, refIds)}"
                    }
                    "{ $body }"
                } finally {
                    ancestors.removeAt(ancestors.size - 1)
                }
            }
        }
        else -> value.toString()
    }

    private fun refIdFor(obj: Any, refIds: MutableList<Pair<Any, Int>>): Int {
        for ((existing, id) in refIds) {
            if (existing === obj) return id
        }
        val id = refIds.size + 1
        refIds.add(obj to id)
        return id
    }

    private fun deepEquals(a: Any?, b: Any?, seen: MutableList<Pair<Any, Any>>): Boolean {
        if (a == null || b == null) return a === b
        if (a is Double && b is Double) {
            if (a.isNaN() && b.isNaN()) return true
            if (a == 0.0 && b == 0.0) return (1.0 / a) == (1.0 / b)
            return a == b
        }
        if (a is Float && b is Float) {
            if (a.isNaN() && b.isNaN()) return true
            if (a == 0.0f && b == 0.0f) return (1.0f / a) == (1.0f / b)
            return a == b
        }
        if (a === b) return true
        if (a is KNodeBuffer && b is KNodeBuffer) return a == b
        if (a is ByteArray && b is ByteArray) return a.contentEquals(b)

        for ((x, y) in seen) {
            if ((x === a && y === b) || (x === b && y === a)) return true
        }
        seen.add(a to b)
        try {
            if (a is List<*> && b is List<*>) {
                if (a.size != b.size) return false
                for (i in a.indices) if (!deepEquals(a[i], b[i], seen)) return false
                return true
            }
            if (a is Map<*, *> && b is Map<*, *>) {
                if (a.size != b.size) return false
                for ((k, v) in a) {
                    if (!b.containsKey(k) || !deepEquals(v, b[k], seen)) return false
                }
                return true
            }
            return a == b
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }

    private fun toSafeJson(value: Any?, ancestors: MutableList<Any> = mutableListOf()): String {
        if (value == null || value is Unit) return "null"
        return when (value) {
            is Boolean -> value.toString()
            is Byte, is Short, is Int, is Long -> value.toString()
            is Float -> if (value.isFinite()) formatJsonNumber(value.toDouble(), value.toString()) else "null"
            is Double -> if (value.isFinite()) formatJsonNumber(value, value.toString()) else "null"
            is String -> jsonQuote(value)
            is Char -> jsonQuote(value.toString())
            is KNodeBuffer -> {
                val data = ArrayList<Int>(value.length)
                for (i in 0 until value.length) data.add(value[i].toInt() and 0xFF)
                "{\"type\":\"Buffer\",\"data\":[${data.joinToString(",")}]}"
            }
            is List<*> -> {
                if (ancestors.any { it === value }) return "\"[Circular]\""
                ancestors.add(value)
                try {
                    "[${value.joinToString(",") { toSafeJson(it, ancestors) }}]"
                } finally {
                    ancestors.removeAt(ancestors.size - 1)
                }
            }
            is Array<*> -> {
                if (ancestors.any { it === value }) return "\"[Circular]\""
                ancestors.add(value)
                try {
                    "[${value.joinToString(",") { toSafeJson(it, ancestors) }}]"
                } finally {
                    ancestors.removeAt(ancestors.size - 1)
                }
            }
            is Map<*, *> -> {
                if (ancestors.any { it === value }) return "\"[Circular]\""
                ancestors.add(value)
                try {
                    val entries = value.entries.joinToString(",") { (k, v) ->
                        "${jsonQuote(k?.toString() ?: "null")}:${toSafeJson(v, ancestors)}"
                    }
                    "{$entries}"
                } finally {
                    ancestors.removeAt(ancestors.size - 1)
                }
            }
            else -> jsonQuote(value.toString())
        }
    }

    private fun formatJsonNumber(d: Double, fallback: String): String {
        if (d == 0.0) return "0"
        val asLong = d.toLong()
        return if (asLong.toDouble() == d && d >= -9_007_199_254_740_991.0 && d <= 9_007_199_254_740_991.0) {
            asLong.toString()
        } else {
            fallback
        }
    }

    private fun jsonQuote(s: String): String = buildString(s.length + 2) {
        append('"')
        for (ch in s) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch.code < 0x20) {
                    append("\\u00")
                    append("0123456789abcdef"[ch.code ushr 4])
                    append("0123456789abcdef"[ch.code and 0x0F])
                } else {
                    append(ch)
                }
            }
        }
        append('"')
    }

    private companion object {
        val ANSI_VT_REGEX = Regex("[\u001B\u009B]\\[[()#;?]*(?:[0-9]{1,4}(?:;[0-9]{0,4})*)?[0-9A-ORZcf-nqry=><~]")

        val systemErrors: Map<Int, Pair<String, String>> = mapOf(
            -1 to ("EPERM" to "operation not permitted"),
            -2 to ("ENOENT" to "no such file or directory"),
            -5 to ("EIO" to "i/o error"),
            -9 to ("EBADF" to "bad file descriptor"),
            -13 to ("EACCES" to "permission denied"),
            -16 to ("EBUSY" to "resource busy or locked"),
            -17 to ("EEXIST" to "file already exists"),
            -20 to ("ENOTDIR" to "not a directory"),
            -21 to ("EISDIR" to "illegal operation on a directory"),
            -22 to ("EINVAL" to "invalid argument"),
            -110 to ("ETIMEDOUT" to "connection timed out"),
            -111 to ("ECONNREFUSED" to "connection refused")
        )
    }
}
