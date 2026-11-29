package com.nexustools.knode.jest.snapshot

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.expect.AsymmetricMatcher
import com.nexustools.knode.jest.expect.UnsetMatcherValue

/**
 * Deterministic canonical pretty-printer for snapshots and assertion diffs across all KMP targets.
 */
object PrettyFormat {
    fun format(
        value: Any?,
        serializers: List<SnapshotSerializer> = emptyList(),
        indentStep: Int = 2
    ): String {
        val seen = mutableListOf<Any>()
        return serializeValue(value, serializers, indentStep, 0, seen)
    }

    fun formatCompact(value: Any?): String = when (value) {
        null -> "null"
        UnsetMatcherValue -> "undefined"
        is String -> quoteString(value)
        is Char -> "'$value'"
        is Double -> formatDouble(value)
        is Float -> formatFloat(value)
        is Boolean, is Byte, is Short, is Int, is Long -> value.toString()
        is AsymmetricMatcher -> value.describe()
        is Regex -> "/${value.pattern}/"
        is KNodeBuffer -> {
            val hex = value.toString(KNodeBufferEncoding.HEX).chunked(2).joinToString(" ")
            if (hex.isEmpty()) "<Buffer>" else "<Buffer $hex>"
        }
        is Throwable -> "[${value::class.simpleName ?: "Throwable"}: ${value.message ?: ""}]"
        else -> format(value, emptyList(), indentStep = 2)
            .lineSequence()
            .joinToString(" ") { it.trim() }
    }

    private fun serializeValue(
        value: Any?,
        serializers: List<SnapshotSerializer>,
        indentStep: Int,
        depth: Int,
        seen: MutableList<Any>
    ): String {
        for (i in serializers.indices.reversed()) {
            val serializer = serializers[i]
            if (serializer.test(value)) {
                return serializer.print(
                    value,
                    { child, childIndent ->
                        serializeValue(child, serializers, indentStep, childIndent, seen)
                    },
                    depth
                )
            }
        }
        return when (value) {
            null -> "null"
            UnsetMatcherValue -> "undefined"
            is AsymmetricMatcher -> value.describe()
            is String -> quoteString(value)
            is Char -> "'$value'"
            is Boolean, is Byte, is Short, is Int, is Long -> value.toString()
            is Double -> formatDouble(value)
            is Float -> formatFloat(value)
            is Regex -> "/${value.pattern}/"
            is KNodeBuffer -> {
                val hex = value.toString(KNodeBufferEncoding.HEX).chunked(2).joinToString(" ")
                if (hex.isEmpty()) "<Buffer>" else "<Buffer $hex>"
            }
            is Throwable -> "[${value::class.simpleName ?: "Throwable"}: ${value.message ?: ""}]"
            is ByteArray -> formatSequence("ByteArray", value.map { it }, serializers, indentStep, depth, seen)
            is ShortArray -> formatSequence("ShortArray", value.map { it }, serializers, indentStep, depth, seen)
            is IntArray -> formatSequence("IntArray", value.map { it }, serializers, indentStep, depth, seen)
            is LongArray -> formatSequence("LongArray", value.map { it }, serializers, indentStep, depth, seen)
            is FloatArray -> formatSequence("FloatArray", value.map { it }, serializers, indentStep, depth, seen)
            is DoubleArray -> formatSequence("DoubleArray", value.map { it }, serializers, indentStep, depth, seen)
            is BooleanArray -> formatSequence("BooleanArray", value.map { it }, serializers, indentStep, depth, seen)
            is CharArray -> formatSequence("CharArray", value.map { it }, serializers, indentStep, depth, seen)
            else -> serializeComposite(value, serializers, indentStep, depth, seen)
        }
    }

    private fun serializeComposite(
        value: Any,
        serializers: List<SnapshotSerializer>,
        indentStep: Int,
        depth: Int,
        seen: MutableList<Any>
    ): String {
        if (seen.any { it === value }) {
            return "[Circular]"
        }
        seen.add(value)
        try {
            return when (value) {
                is Pair<*, *> -> formatSequence(
                    "Pair",
                    listOf(value.first, value.second),
                    serializers,
                    indentStep,
                    depth,
                    seen
                )
                is Triple<*, *, *> -> formatSequence(
                    "Triple",
                    listOf(value.first, value.second, value.third),
                    serializers,
                    indentStep,
                    depth,
                    seen
                )
                is Array<*> -> formatSequence("Array", value.toList(), serializers, indentStep, depth, seen)
                is List<*> -> formatSequence("Array", value, serializers, indentStep, depth, seen)
                is Set<*> -> formatSequence("Set", value.toList(), serializers, indentStep, depth, seen)
                is Map<*, *> -> formatMap(value, serializers, indentStep, depth, seen)
                else -> value.toString()
            }
        } finally {
            seen.removeAt(seen.size - 1)
        }
    }

    private fun formatSequence(
        label: String,
        items: List<Any?>,
        serializers: List<SnapshotSerializer>,
        indentStep: Int,
        depth: Int,
        seen: MutableList<Any>
    ): String {
        if (items.isEmpty()) return "$label []"
        val outerPad = " ".repeat(depth * indentStep)
        val innerPad = " ".repeat((depth + 1) * indentStep)
        return buildString {
            append(label).append(" [\n")
            for (i in items.indices) {
                append(innerPad)
                append(serializeValue(items[i], serializers, indentStep, depth + 1, seen))
                append(",\n")
            }
            append(outerPad).append(']')
        }
    }

    private fun formatMap(
        map: Map<*, *>,
        serializers: List<SnapshotSerializer>,
        indentStep: Int,
        depth: Int,
        seen: MutableList<Any>
    ): String {
        if (map.isEmpty()) return "Object {}"
        val outerPad = " ".repeat(depth * indentStep)
        val innerPad = " ".repeat((depth + 1) * indentStep)
        val sortedEntries = map.entries.sortedBy { it.key?.toString() ?: "" }
        return buildString {
            append("Object {\n")
            for (i in sortedEntries.indices) {
                val entry = sortedEntries[i]
                val keyText = serializeValue(entry.key, serializers, indentStep, depth + 1, seen)
                val valText = serializeValue(entry.value, serializers, indentStep, depth + 1, seen)
                append(innerPad).append(keyText).append(": ").append(valText).append(",\n")
            }
            append(outerPad).append('}')
        }
    }

    private fun formatDouble(value: Double): String = when {
        value.isNaN() -> "NaN"
        value == Double.POSITIVE_INFINITY -> "Infinity"
        value == Double.NEGATIVE_INFINITY -> "-Infinity"
        value == 0.0 && (1.0 / value) < 0.0 -> "-0"
        else -> value.toString()
    }

    private fun formatFloat(value: Float): String = when {
        value.isNaN() -> "NaN"
        value == Float.POSITIVE_INFINITY -> "Infinity"
        value == Float.NEGATIVE_INFINITY -> "-Infinity"
        value == 0.0f && (1.0f / value) < 0.0f -> "-0"
        else -> value.toString()
    }

    private fun quoteString(value: String): String = buildString(value.length + 2) {
        append('"')
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }
}
