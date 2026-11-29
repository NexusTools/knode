package com.nexustools.knode.mail.common

/**
 * RFC 5322 email mailbox descriptor (`displayName <localPart@domain>`).
 */
data class MailAddress(
    val address: String,
    val displayName: String? = null
) {
    val localPart: String
        get() = address.substringBefore('@', address)

    val domain: String
        get() = address.substringAfter('@', "")

    fun format(encodeNonAscii: Boolean = true): String {
        val cleanAddr = address.trim()
        val name = displayName?.trim()?.takeIf { it.isNotEmpty() } ?: return cleanAddr
        val formattedName = if (encodeNonAscii && name.any { it.code > 127 }) {
            MimeEncoder.encodeRfc2047Word(name)
        } else if (name.any { it in SPECIAL_CHARS }) {
            "\"${name.replace("\\", "\\\\").replace("\"", "\\\"")}\""
        } else {
            name
        }
        return "$formattedName <$cleanAddr>"
    }

    override fun toString(): String = format(encodeNonAscii = false)

    companion object {
        private val SPECIAL_CHARS = setOf('(', ')', '<', '>', '[', ']', ':', ';', '@', '\\', ',', '.', '"')

        fun parse(raw: String): MailAddress {
            val unfolded = MimeEncoder.decodeRfc2047Words(MimeHeaders.unfold(raw)).trim()
            if (unfolded.isEmpty()) {
                throw MailException("Empty mail address")
            }
            val ltIdx = lastUnquotedIndexOf(unfolded, '<')
            val gtIdx = lastUnquotedIndexOf(unfolded, '>')
            if (ltIdx >= 0 && gtIdx > ltIdx) {
                val addr = unfolded.substring(ltIdx + 1, gtIdx).trim()
                val rawName = unfolded.substring(0, ltIdx).trim()
                val name = unquoteDisplayName(rawName).takeIf { it.isNotEmpty() }
                if (!addr.contains('@') && addr.isNotEmpty()) {
                    return MailAddress(addr, name)
                }
                return MailAddress(addr, name)
            }
            val clean = unfolded.removePrefix("<").removeSuffix(">").trim()
            return MailAddress(clean, null)
        }

        fun parseList(raw: String): List<MailAddress> {
            val items = mutableListOf<String>()
            val current = StringBuilder()
            var inQuotes = false
            var escaped = false
            var inAngles = false
            for (ch in raw) {
                if (escaped) {
                    current.append(ch)
                    escaped = false
                    continue
                }
                when (ch) {
                    '\\' -> {
                        current.append(ch)
                        escaped = true
                    }
                    '"' -> {
                        inQuotes = !inQuotes
                        current.append(ch)
                    }
                    '<' -> {
                        if (!inQuotes) inAngles = true
                        current.append(ch)
                    }
                    '>' -> {
                        if (!inQuotes) inAngles = false
                        current.append(ch)
                    }
                    ',' -> {
                        if (!inQuotes && !inAngles) {
                            val token = current.toString().trim()
                            if (token.isNotEmpty()) items.add(token)
                            current.clear()
                        } else {
                            current.append(ch)
                        }
                    }
                    else -> current.append(ch)
                }
            }
            val tail = current.toString().trim()
            if (tail.isNotEmpty()) items.add(tail)
            return items.map(::parse)
        }

        private fun lastUnquotedIndexOf(str: String, target: Char): Int {
            var inQuotes = false
            var escaped = false
            var found = -1
            for (i in str.indices) {
                val ch = str[i]
                if (escaped) {
                    escaped = false
                    continue
                }
                if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inQuotes = !inQuotes
                } else if (ch == target && !inQuotes) {
                    found = i
                }
            }
            return found
        }

        private fun unquoteDisplayName(raw: String): String {
            if (raw.length >= 2 && raw.startsWith("\"") && raw.endsWith("\"")) {
                val inner = raw.substring(1, raw.length - 1)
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
            return raw
        }
    }
}
