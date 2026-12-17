package com.nexustools.knode.modules.util

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeUtilInspectOptions

/**
 * Recursive value inspector, printf-style formatter, JSON serializer, and ANSI VT stripper.
 */
object UtilInspector {
    private val VT_REGEX = Regex(
        "(?:\\u001B\\][^\\u0007\\u001B]*(?:\\u0007|\\u001B\\\\)|[\\u001B\\u009B][\\[\\]()#;?]*(?:[0-9]{1,4}(?:;[0-9]{0,4})*)?[0-9A-ORZcf-nqry=><~])"
    )

    private const val ANSI_RESET = "\u001B[39m"
    private const val ANSI_GREEN = "\u001B[32m"
    private const val ANSI_YELLOW = "\u001B[33m"
    private const val ANSI_CYAN = "\u001B[36m"
    private const val ANSI_MAGENTA = "\u001B[35m"
    private const val ANSI_BOLD = "\u001B[1m"
    private const val ANSI_BOLD_RESET = "\u001B[22m"
    private const val ANSI_RED = "\u001B[31m"

    fun format(formatStr: String, vararg args: Any?): String =
        formatWithOptions(KNodeUtilInspectOptions(), formatStr, *args)

    fun formatWithOptions(
        options: KNodeUtilInspectOptions,
        formatStr: String,
        vararg args: Any?
    ): String {
        if (args.isEmpty()) return formatStr
        val sb = StringBuilder(formatStr.length + 32)
        var argIndex = 0
        var i = 0
        while (i < formatStr.length) {
            val ch = formatStr[i]
            if (ch == '%' && i + 1 < formatStr.length) {
                val spec = formatStr[i + 1]
                if (spec == '%') {
                    sb.append('%')
                    i += 2
                    continue
                }
                if (argIndex < args.size) {
                    val arg = args[argIndex]
                    when (spec) {
                        's' -> {
                            sb.append(formatStringArg(arg))
                            argIndex++
                            i += 2
                            continue
                        }
                        'd' -> {
                            sb.append(formatNumberArg(arg))
                            argIndex++
                            i += 2
                            continue
                        }
                        'i' -> {
                            sb.append(formatIntArg(arg))
                            argIndex++
                            i += 2
                            continue
                        }
                        'f' -> {
                            sb.append(formatFloatArg(arg))
                            argIndex++
                            i += 2
                            continue
                        }
                        'j' -> {
                            sb.append(toSafeJson(arg))
                            argIndex++
                            i += 2
                            continue
                        }
                        'o', 'O' -> {
                            sb.append(inspect(arg, options))
                            argIndex++
                            i += 2
                            continue
                        }
                        'c' -> {
                            argIndex++
                            i += 2
                            continue
                        }
                    }
                }
            }
            sb.append(ch)
            i++
        }

        while (argIndex < args.size) {
            val extra = args[argIndex++]
            if (sb.isNotEmpty()) sb.append(' ')
            if (extra is String) {
                sb.append(extra)
            } else {
                sb.append(inspect(extra, options))
            }
        }
        return sb.toString()
    }

    fun formatArguments(options: KNodeUtilInspectOptions, args: Array<out Any?>): String {
        if (args.isEmpty()) return ""
        val first = args[0]
        if (first is String) {
            val rest = Array(args.size - 1) { idx -> args[idx + 1] }
            return formatWithOptions(options, first, *rest)
        }
        return args.joinToString(" ") { arg ->
            if (arg is String) arg else inspect(arg, options)
        }
    }

    fun inspect(
        value: Any?,
        options: KNodeUtilInspectOptions = KNodeUtilInspectOptions()
    ): String {
        val state = InspectState(options)
        return inspectValue(value, depth = 0, state = state)
    }

    fun stripVTControlCharacters(str: String): String =
        if (str.isEmpty()) str else VT_REGEX.replace(str, "")

    private class InspectState(val options: KNodeUtilInspectOptions) {
        val activeAncestors = mutableListOf<Any>()
        val assignedRefIds = mutableListOf<Pair<Any, Int>>()
        var nextRefId: Int = 1

        fun isAncestor(obj: Any): Boolean = activeAncestors.any { it === obj }

        fun refIdFor(obj: Any): Int {
            for ((existing, id) in assignedRefIds) {
                if (existing === obj) return id
            }
            val id = nextRefId++
            assignedRefIds.add(obj to id)
            return id
        }

        fun push(obj: Any) {
            activeAncestors.add(obj)
        }

        fun pop() {
            if (activeAncestors.isNotEmpty()) {
                activeAncestors.removeAt(activeAncestors.size - 1)
            }
        }
    }

    private fun inspectValue(value: Any?, depth: Int, state: InspectState): String {
        if (value == null) return style("null", ANSI_BOLD, ANSI_BOLD_RESET, state.options.colors)
        return when (value) {
            is Unit -> style("undefined", ANSI_CYAN, ANSI_RESET, state.options.colors)
            is Boolean -> style(value.toString(), ANSI_YELLOW, ANSI_RESET, state.options.colors)
            is Byte, is Short, is Int, is Float, is Double ->
                style(formatSimpleNumber(value), ANSI_YELLOW, ANSI_RESET, state.options.colors)
            is Long -> style("${value}n", ANSI_YELLOW, ANSI_RESET, state.options.colors)
            is Char -> style("'${escapeString(value.toString())}'", ANSI_GREEN, ANSI_RESET, state.options.colors)
            is String -> inspectString(value, state.options)
            is Regex -> style("/${value.pattern}/", ANSI_RED, ANSI_RESET, state.options.colors)
            is KNodeBuffer -> inspectBuffer(value, state.options)
            is Throwable -> inspectThrowable(value)
            is ByteArray -> inspectPrimitiveSequence("ByteArray", value.size, state) { i -> value[i].toInt() }
            is ShortArray -> inspectPrimitiveSequence("ShortArray", value.size, state) { i -> value[i].toInt() }
            is IntArray -> inspectPrimitiveSequence("IntArray", value.size, state) { i -> value[i] }
            is LongArray -> inspectPrimitiveSequence("LongArray", value.size, state) { i -> value[i] }
            is FloatArray -> inspectPrimitiveSequence("FloatArray", value.size, state) { i -> value[i] }
            is DoubleArray -> inspectPrimitiveSequence("DoubleArray", value.size, state) { i -> value[i] }
            is BooleanArray -> inspectPrimitiveSequence("BooleanArray", value.size, state) { i -> value[i] }
            is CharArray -> inspectPrimitiveSequence("CharArray", value.size, state) { i -> value[i] }
            is Pair<*, *> -> inspectContainer(value, depth, state) {
                listOf(
                    inspectValue(value.first, depth + 1, state),
                    inspectValue(value.second, depth + 1, state)
                )
            }
            is Triple<*, *, *> -> inspectContainer(value, depth, state) {
                listOf(
                    inspectValue(value.first, depth + 1, state),
                    inspectValue(value.second, depth + 1, state),
                    inspectValue(value.third, depth + 1, state)
                )
            }
            is Array<*> -> inspectListLike(value, value.size, prefix = null, depth = depth, state = state) { i -> value[i] }
            is List<*> -> inspectListLike(value, value.size, prefix = null, depth = depth, state = state) { i -> value[i] }
            is Set<*> -> inspectSet(value, depth, state)
            is Map<*, *> -> inspectMap(value, depth, state)
            else -> value.toString()
        }
    }

    private fun inspectString(str: String, options: KNodeUtilInspectOptions): String {
        val maxLen = options.maxStringLength
        val truncated = if (maxLen >= 0 && str.length > maxLen) {
            val remainder = str.length - maxLen
            "'${escapeString(str.substring(0, maxLen))}'... $remainder more character${if (remainder == 1) "" else "s"}"
        } else {
            "'${escapeString(str)}'"
        }
        return style(truncated, ANSI_GREEN, ANSI_RESET, options.colors)
    }

    private fun inspectBuffer(buf: KNodeBuffer, options: KNodeUtilInspectOptions): String {
        val limit = if (options.maxArrayLength >= 0) minOf(buf.length, options.maxArrayLength) else buf.length
        val sb = StringBuilder("<Buffer")
        for (i in 0 until limit) {
            val v = buf[i].toInt() and 0xFF
            sb.append(' ')
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        val remaining = buf.length - limit
        if (remaining > 0) {
            sb.append(" ... ").append(remaining).append(" more byte")
            if (remaining != 1) sb.append('s')
        }
        sb.append('>')
        return sb.toString()
    }

    private fun inspectThrowable(err: Throwable): String {
        val name = err::class.simpleName ?: "Error"
        val base = if (err.message.isNullOrEmpty()) name else "$name: ${err.message}"
        return if (err is KNodeException && err.code != null) "$base [${err.code}]" else base
    }

    private fun inspectPrimitiveSequence(
        typeName: String,
        size: Int,
        state: InspectState,
        elementAt: (Int) -> Any?
    ): String {
        val limit = if (state.options.maxArrayLength >= 0) minOf(size, state.options.maxArrayLength) else size
        val parts = ArrayList<String>(limit + 1)
        for (i in 0 until limit) {
            parts.add(inspectValue(elementAt(i), 0, state))
        }
        val remaining = size - limit
        if (remaining > 0) {
            parts.add("... $remaining more item${if (remaining == 1) "" else "s"}")
        }
        return if (parts.isEmpty()) "$typeName(0) []" else "$typeName($size) [ ${parts.joinToString(", ")} ]"
    }

    private inline fun inspectContainer(
        obj: Any,
        depth: Int,
        state: InspectState,
        renderElements: () -> List<String>
    ): String {
        if (state.isAncestor(obj)) {
            val id = state.refIdFor(obj)
            return style("[Circular *$id]", ANSI_CYAN, ANSI_RESET, state.options.colors)
        }
        val maxDepth = state.options.depth
        if (maxDepth != null && depth > maxDepth) {
            return style("[Object]", ANSI_CYAN, ANSI_RESET, state.options.colors)
        }
        state.push(obj)
        return try {
            "(${renderElements().joinToString(", ")})"
        } finally {
            state.pop()
        }
    }

    private inline fun inspectListLike(
        obj: Any,
        size: Int,
        prefix: String?,
        depth: Int,
        state: InspectState,
        elementAt: (Int) -> Any?
    ): String {
        if (state.isAncestor(obj)) {
            val id = state.refIdFor(obj)
            return style("[Circular *$id]", ANSI_CYAN, ANSI_RESET, state.options.colors)
        }
        val maxDepth = state.options.depth
        if (maxDepth != null && depth > maxDepth) {
            return style("[Array]", ANSI_CYAN, ANSI_RESET, state.options.colors)
        }
        if (size == 0) return if (prefix != null) "$prefix []" else "[]"
        state.push(obj)
        try {
            val limit = if (state.options.maxArrayLength >= 0) minOf(size, state.options.maxArrayLength) else size
            val rendered = ArrayList<String>(limit + 1)
            for (i in 0 until limit) {
                rendered.add(inspectValue(elementAt(i), depth + 1, state))
            }
            val remaining = size - limit
            if (remaining > 0) {
                rendered.add("... $remaining more item${if (remaining == 1) "" else "s"}")
            }
            val body = if (state.options.compact) {
                "[ ${rendered.joinToString(", ")} ]"
            } else {
                val indent = "  ".repeat(depth + 1)
                val closeIndent = "  ".repeat(depth)
                "[\n$indent${rendered.joinToString(",\n$indent")}\n$closeIndent]"
            }
            return if (prefix != null) "$prefix $body" else body
        } finally {
            state.pop()
        }
    }

    private fun inspectSet(set: Set<*>, depth: Int, state: InspectState): String {
        if (state.isAncestor(set)) {
            val id = state.refIdFor(set)
            return style("[Circular *$id]", ANSI_CYAN, ANSI_RESET, state.options.colors)
        }
        val maxDepth = state.options.depth
        if (maxDepth != null && depth > maxDepth) {
            return style("[Set]", ANSI_CYAN, ANSI_RESET, state.options.colors)
        }
        if (set.isEmpty()) return "Set(0) {}"
        state.push(set)
        try {
            val items = if (state.options.sorted) {
                set.sortedBy { it?.toString() ?: "" }
            } else {
                set.toList()
            }
            val limit = if (state.options.maxArrayLength >= 0) minOf(items.size, state.options.maxArrayLength) else items.size
            val rendered = ArrayList<String>(limit + 1)
            for (i in 0 until limit) {
                rendered.add(inspectValue(items[i], depth + 1, state))
            }
            val remaining = items.size - limit
            if (remaining > 0) {
                rendered.add("... $remaining more item${if (remaining == 1) "" else "s"}")
            }
            return "Set(${set.size}) { ${rendered.joinToString(", ")} }"
        } finally {
            state.pop()
        }
    }

    private fun inspectMap(map: Map<*, *>, depth: Int, state: InspectState): String {
        if (state.isAncestor(map)) {
            val id = state.refIdFor(map)
            return style("[Circular *$id]", ANSI_CYAN, ANSI_RESET, state.options.colors)
        }
        val maxDepth = state.options.depth
        if (maxDepth != null && depth > maxDepth) {
            return style("[Object]", ANSI_CYAN, ANSI_RESET, state.options.colors)
        }
        if (map.isEmpty()) return "{}"
        state.push(map)
        try {
            val entries = if (state.options.sorted) {
                map.entries.sortedBy { it.key?.toString() ?: "" }
            } else {
                map.entries.toList()
            }
            val rendered = ArrayList<String>(entries.size)
            for ((k, v) in entries) {
                val keyText = when {
                    k is String && isPlainIdentifier(k) -> k
                    k is String -> inspectString(k, state.options)
                    else -> inspectValue(k, depth + 1, state)
                }
                rendered.add("$keyText: ${inspectValue(v, depth + 1, state)}")
            }
            return if (state.options.compact) {
                "{ ${rendered.joinToString(", ")} }"
            } else {
                val indent = "  ".repeat(depth + 1)
                val closeIndent = "  ".repeat(depth)
                "{\n$indent${rendered.joinToString(",\n$indent")}\n$closeIndent}"
            }
        } finally {
            state.pop()
        }
    }

    private fun isPlainIdentifier(name: String): Boolean {
        if (name.isEmpty()) return false
        val first = name[0]
        if (!first.isLetter() && first != '_' && first != '$') return false
        for (i in 1 until name.length) {
            val c = name[i]
            if (!c.isLetterOrDigit() && c != '_' && c != '$') return false
        }
        return true
    }

    private fun escapeString(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '\'' -> append("\\'")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                else -> append(ch)
            }
        }
    }

    private fun style(text: String, prefix: String, suffix: String, colors: Boolean): String =
        if (colors) "$prefix$text$suffix" else text

    private fun formatStringArg(arg: Any?): String = when (arg) {
        null -> "null"
        is Unit -> "undefined"
        is String -> arg
        else -> arg.toString()
    }

    private fun formatNumberArg(arg: Any?): String = when (arg) {
        null -> "0"
        is Number -> formatSimpleNumber(arg)
        is Boolean -> if (arg) "1" else "0"
        is String -> {
            val trimmed = arg.trim()
            if (trimmed.isEmpty()) "0"
            else trimmed.toDoubleOrNull()?.let { formatSimpleNumber(it) } ?: "NaN"
        }
        else -> "NaN"
    }

    private fun formatIntArg(arg: Any?): String = when (arg) {
        null -> "NaN"
        is Long -> arg.toString()
        is Double -> if (arg.isFinite()) arg.toLong().toString() else "NaN"
        is Float -> if (arg.isFinite()) arg.toLong().toString() else "NaN"
        is Int -> arg.toString()
        is Short -> arg.toString()
        is Byte -> arg.toString()
        is String -> arg.trim().toLongOrNull()?.toString() ?: "NaN"
        else -> "NaN"
    }

    private fun formatFloatArg(arg: Any?): String = when (arg) {
        null -> "NaN"
        is Long -> "${arg}.0"
        is Double -> formatDoublePercentF(arg)
        is Float -> formatDoublePercentF(arg.toDouble())
        is Int, is Short, is Byte -> "${arg}.0"
        is String -> arg.trim().toDoubleOrNull()?.let { formatDoublePercentF(it) } ?: "NaN"
        else -> "NaN"
    }

    private fun formatDoublePercentF(d: Double): String {
        if (d.isNaN()) return "NaN"
        if (d == Double.POSITIVE_INFINITY) return "Infinity"
        if (d == Double.NEGATIVE_INFINITY) return "-Infinity"
        if (d == 0.0 && d.toRawBits() == (-0.0).toRawBits()) return "-0.0"
        val s = d.toString()
        return if ('.' !in s && 'e' !in s && 'E' !in s) "$s.0" else s
    }

    private fun formatSimpleNumber(n: Any): String {
        if (n is Double) {
            if (n.isNaN()) return "NaN"
            if (n == Double.POSITIVE_INFINITY) return "Infinity"
            if (n == Double.NEGATIVE_INFINITY) return "-Infinity"
            if (n == 0.0) return if (n.toRawBits() == (-0.0).toRawBits()) "-0" else "0"
            val asLong = n.toLong()
            if (asLong.toDouble() == n && n >= -9_007_199_254_740_991.0 && n <= 9_007_199_254_740_991.0) {
                return asLong.toString()
            }
        }
        if (n is Float) {
            if (n.isNaN()) return "NaN"
            if (n == Float.POSITIVE_INFINITY) return "Infinity"
            if (n == Float.NEGATIVE_INFINITY) return "-Infinity"
            if (n == 0.0f) return if (n.toRawBits() == (-0.0f).toRawBits()) "-0" else "0"
            val asLong = n.toLong()
            if (asLong.toFloat() == n) return asLong.toString()
        }
        return n.toString()
    }

    private fun toSafeJson(value: Any?, ancestors: MutableList<Any> = mutableListOf()): String {
        if (value == null || value is Unit) return "null"
        return when (value) {
            is Boolean -> value.toString()
            is Long -> value.toString()
            is Float -> if (value.isFinite()) formatSimpleNumber(value) else "null"
            is Double -> if (value.isFinite()) formatSimpleNumber(value) else "null"
            is Byte, is Short, is Int -> value.toString()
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
}
