package com.nexustools.knode.mail.common

/**
 * Structured MIME `Content-Type` header (`type/subtype; param=value`) with RFC 2231 support.
 */
data class MimeContentType(
    val type: String,
    val subtype: String,
    val parameters: Map<String, String> = emptyMap()
) {
    val mediaType: String
        get() = "${type.lowercase()}/${subtype.lowercase()}"

    val isMultipart: Boolean
        get() = type.equals("multipart", ignoreCase = true)

    val charset: String?
        get() = parameters.entries.firstOrNull { it.key.equals("charset", ignoreCase = true) }?.value

    val boundary: String?
        get() = parameters.entries.firstOrNull { it.key.equals("boundary", ignoreCase = true) }?.value

    val name: String?
        get() = parameters.entries.firstOrNull { it.key.equals("name", ignoreCase = true) }?.value

    fun format(): String = buildString {
        append(mediaType)
        for ((k, v) in parameters) {
            append("; ").append(k).append('=')
            if (v.any { it.isWhitespace() || it in ";\"=<>@,;:\\/[]?" }) {
                append('"').append(v.replace("\\", "\\\\").replace("\"", "\\\"")).append('"')
            } else {
                append(v)
            }
        }
    }

    override fun toString(): String = format()

    companion object {
        fun parse(raw: String?): MimeContentType {
            if (raw.isNullOrBlank()) {
                return MimeContentType("text", "plain", mapOf("charset" to "us-ascii"))
            }
            val segments = splitSemicolonUnquoted(raw)
            val main = segments.firstOrNull()?.trim().orEmpty()
            val slashIdx = main.indexOf('/')
            val type = if (slashIdx > 0) main.substring(0, slashIdx).trim().lowercase() else "application"
            val subtype = if (slashIdx > 0) main.substring(slashIdx + 1).trim().lowercase() else "octet-stream"

            val rawParams = linkedMapOf<String, String>()
            val continuations = linkedMapOf<String, MutableList<Pair<Int, String>>>()

            for (i in 1 until segments.size) {
                val seg = segments[i].trim()
                if (seg.isEmpty()) continue
                val eq = seg.indexOf('=')
                if (eq <= 0) continue
                val key = seg.substring(0, eq).trim().lowercase()
                var valPart = seg.substring(eq + 1).trim()
                valPart = unquote(valPart)
                val starIdx = key.indexOf('*')
                if (starIdx > 0) {
                    val baseKey = key.substring(0, starIdx)
                    val suffix = key.substring(starIdx + 1)
                    if (suffix.isEmpty()) {
                        rawParams[baseKey] = decodeRfc2231Value(valPart)
                    } else {
                        val seqStr = suffix.removeSuffix("*")
                        val seqNum = seqStr.toIntOrNull()
                        if (seqNum != null) {
                            val list = continuations.getOrPut(baseKey) { mutableListOf() }
                            list.add(seqNum to valPart)
                        } else {
                            rawParams[key] = valPart
                        }
                    }
                } else {
                    rawParams[key] = MimeEncoder.decodeRfc2047Words(valPart)
                }
            }

            for ((baseKey, parts) in continuations) {
                val combined = parts.sortedBy { it.first }.joinToString("") { it.second }
                rawParams[baseKey] = decodeRfc2231Value(combined)
            }

            return MimeContentType(type, subtype, rawParams)
        }

        internal fun splitSemicolonUnquoted(input: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var inQuotes = false
            var escaped = false
            for (ch in input) {
                if (escaped) {
                    cur.append(ch)
                    escaped = false
                    continue
                }
                when (ch) {
                    '\\' -> {
                        cur.append(ch)
                        escaped = true
                    }
                    '"' -> {
                        inQuotes = !inQuotes
                        cur.append(ch)
                    }
                    ';' -> {
                        if (!inQuotes) {
                            out.add(cur.toString())
                            cur.clear()
                        } else {
                            cur.append(ch)
                        }
                    }
                    else -> cur.append(ch)
                }
            }
            out.add(cur.toString())
            return out
        }

        internal fun unquote(value: String): String {
            if (value.length >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                val inner = value.substring(1, value.length - 1)
                val sb = StringBuilder(inner.length)
                var i = 0
                while (i < inner.length) {
                    val ch = inner[i]
                    if (ch == '\\' && i + 1 < inner.length) {
                        sb.append(inner[i + 1])
                        i += 2
                    } else {
                        sb.append(ch)
                        i++
                    }
                }
                return sb.toString()
            }
            return value
        }

        internal fun decodeRfc2231Value(raw: String): String {
            val firstQuote = raw.indexOf('\'')
            val secondQuote = if (firstQuote >= 0) raw.indexOf('\'', firstQuote + 1) else -1
            val encoded = if (secondQuote >= 0) raw.substring(secondQuote + 1) else raw
            val out = mutableListOf<Byte>()
            var i = 0
            while (i < encoded.length) {
                if (encoded[i] == '%' && i + 2 < encoded.length) {
                    val hi = encoded[i + 1].digitToIntOrNull(16)
                    val lo = encoded[i + 2].digitToIntOrNull(16)
                    if (hi != null && lo != null) {
                        out.add(((hi shl 4) or lo).toByte())
                        i += 3
                        continue
                    }
                }
                out.add(encoded[i].code.toByte())
                i++
            }
            return out.toByteArray().decodeToString()
        }
    }
}
