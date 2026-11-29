package com.nexustools.knode.jest.dsl

import com.nexustools.knode.jest.snapshot.PrettyFormat
import kotlin.math.roundToLong

/**
 * Internal Jest `describe.each` / `it.each` printf and `$prop` template formatter.
 */
internal object JestEachFormatter {
    fun formatTitle(template: String, row: Any?, index: Int): String {
        val args = unpackArgs(row)
        var argCursor = 0
        val out = StringBuilder(template.length + 16)
        var i = 0
        while (i < template.length) {
            val ch = template[i]
            if (ch == '%' && i + 1 < template.length) {
                val spec = template[i + 1]
                when (spec) {
                    '%' -> {
                        out.append('%')
                        i += 2
                        continue
                    }
                    '#' -> {
                        out.append(index)
                        i += 2
                        continue
                    }
                    's', 'd', 'i', 'f', 'j', 'o' -> {
                        if (argCursor < args.size) {
                            out.append(formatSpecifier(spec, args[argCursor++]))
                        } else {
                            out.append('%').append(spec)
                        }
                        i += 2
                        continue
                    }
                }
            }
            if (ch == '$' && i + 1 < template.length && isPropertyStart(template[i + 1])) {
                var end = i + 1
                while (end < template.length && isPropertyPart(template[end])) {
                    end++
                }
                val path = template.substring(i + 1, end)
                val resolved = resolveProperty(row, path)
                if (resolved.first) {
                    out.append(formatPropertyValue(resolved.second))
                } else {
                    out.append('$').append(path)
                }
                i = end
                continue
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    private fun unpackArgs(row: Any?): List<Any?> = when (row) {
        is Pair<*, *> -> listOf(row.first, row.second)
        is Triple<*, *, *> -> listOf(row.first, row.second, row.third)
        is Array<*> -> row.toList()
        is List<*> -> row
        is ByteArray -> row.map { it }
        is ShortArray -> row.map { it }
        is IntArray -> row.map { it }
        is LongArray -> row.map { it }
        is FloatArray -> row.map { it }
        is DoubleArray -> row.map { it }
        is BooleanArray -> row.map { it }
        is CharArray -> row.map { it }
        else -> listOf(row)
    }

    private fun formatSpecifier(spec: Char, value: Any?): String = when (spec) {
        's' -> value?.toString() ?: "null"
        'd', 'i' -> toLongOrNull(value)?.toString() ?: "NaN"
        'f' -> toDoubleOrNull(value)?.toString() ?: "NaN"
        'j' -> toJsonString(value)
        'o' -> PrettyFormat.formatCompact(value)
        else -> value.toString()
    }

    private fun toLongOrNull(value: Any?): Long? = when (value) {
        is Byte -> value.toLong()
        is Short -> value.toLong()
        is Int -> value.toLong()
        is Long -> value
        is Float -> if (value.isFinite()) value.toLong() else null
        is Double -> if (value.isFinite()) value.toLong() else null
        is String -> value.trim().toDoubleOrNull()?.roundToLong()
        else -> null
    }

    private fun toDoubleOrNull(value: Any?): Double? = when (value) {
        is Number -> value.toDouble()
        is String -> value.trim().toDoubleOrNull()
        else -> null
    }

    private fun toJsonString(value: Any?): String = when (value) {
        null -> "null"
        is String -> buildString {
            append('"')
            for (c in value) {
                when (c) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(c)
                }
            }
            append('"')
        }
        is Boolean, is Int, is Long, is Short, is Byte -> value.toString()
        is Double -> if (value.isFinite()) value.toString() else "null"
        is Float -> if (value.isFinite()) value.toString() else "null"
        is List<*> -> value.joinToString(",", "[", "]") { toJsonString(it) }
        is Array<*> -> value.joinToString(",", "[", "]") { toJsonString(it) }
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") { (k, v) ->
            "${toJsonString(k?.toString() ?: "null")}:${toJsonString(v)}"
        }
        else -> toJsonString(value.toString())
    }

    private fun resolveProperty(row: Any?, path: String): Pair<Boolean, Any?> {
        val segments = path.split('.')
        var current: Any? = row
        for (segment in segments) {
            val lookup = lookupSingleProperty(current, segment)
            if (!lookup.first) return false to null
            current = lookup.second
        }
        return true to current
    }

    private fun lookupSingleProperty(target: Any?, key: String): Pair<Boolean, Any?> {
        if (target == null) return false to null
        when (target) {
            is Map<*, *> -> {
                if (target.containsKey(key)) return true to target[key]
                val intKey = key.toIntOrNull()
                if (intKey != null && target.containsKey(intKey)) return true to target[intKey]
                return false to null
            }
            is Pair<*, *> -> return when (key) {
                "first", "0" -> true to target.first
                "second", "1" -> true to target.second
                else -> false to null
            }
            is Triple<*, *, *> -> return when (key) {
                "first", "0" -> true to target.first
                "second", "1" -> true to target.second
                "third", "2" -> true to target.third
                else -> false to null
            }
            is List<*> -> {
                val idx = key.toIntOrNull() ?: return false to null
                return if (idx in target.indices) true to target[idx] else false to null
            }
            is Array<*> -> {
                val idx = key.toIntOrNull() ?: return false to null
                return if (idx in target.indices) true to target[idx] else false to null
            }
            else -> {
                val parsed = parseDataClassFields(target.toString())
                return if (parsed.containsKey(key)) true to parsed[key] else false to null
            }
        }
    }

    private fun parseDataClassFields(text: String): Map<String, String> {
        val open = text.indexOf('(')
        val close = text.lastIndexOf(')')
        if (open <= 0 || close <= open) return emptyMap()
        val body = text.substring(open + 1, close)
        val result = linkedMapOf<String, String>()
        var depth = 0
        var inString = false
        var start = 0
        for (i in body.indices) {
            val c = body[i]
            if (c == '"' && (i == 0 || body[i - 1] != '\\')) {
                inString = !inString
            } else if (!inString) {
                when (c) {
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> if (depth > 0) depth--
                    ',' -> if (depth == 0) {
                        addParsedField(body.substring(start, i), result)
                        start = i + 1
                    }
                }
            }
        }
        addParsedField(body.substring(start), result)
        return result
    }

    private fun addParsedField(entry: String, out: MutableMap<String, String>) {
        val eq = entry.indexOf('=')
        if (eq <= 0) return
        val k = entry.substring(0, eq).trim()
        val v = entry.substring(eq + 1).trim()
        if (k.isNotEmpty()) {
            out[k] = v
        }
    }

    private fun formatPropertyValue(value: Any?): String = value?.toString() ?: "null"

    private fun isPropertyStart(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '_'

    private fun isPropertyPart(ch: Char): Boolean =
        ch.isLetterOrDigit() || ch == '_' || ch == '.'
}
