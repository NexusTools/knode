package com.nexustools.knode.npm.gradle

internal object KNodeNpmJsonWriter {
    fun writeValue(value: Any?, indent: Int = 0): String = when (value) {
        null -> "null"
        is Boolean -> value.toString()
        is Number -> value.toString()
        is String -> quoteString(value)
        is Map<*, *> -> writeObject(value, indent)
        is Iterable<*> -> writeArray(value, indent)
        else -> quoteString(value.toString())
    }

    private fun writeObject(map: Map<*, *>, indent: Int): String {
        if (map.isEmpty()) return "{}"
        val pad = "  ".repeat(indent + 1)
        val closePad = "  ".repeat(indent)
        val entries = map.entries.joinToString(",\n") { (k, v) ->
            "$pad${quoteString(k.toString())}: ${writeValue(v, indent + 1)}"
        }
        return "{\n$entries\n$closePad}"
    }

    private fun writeArray(items: Iterable<*>, indent: Int): String {
        val list = items.toList()
        if (list.isEmpty()) return "[]"
        val pad = "  ".repeat(indent + 1)
        val closePad = "  ".repeat(indent)
        val entries = list.joinToString(",\n") { item ->
            "$pad${writeValue(item, indent + 1)}"
        }
        return "[\n$entries\n$closePad]"
    }

    fun quoteString(raw: String): String {
        val sb = StringBuilder(raw.length + 2)
        sb.append('"')
        for (ch in raw) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (ch.code < 0x20) {
                    sb.append(String.format("\\u%04x", ch.code))
                } else {
                    sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }
}
