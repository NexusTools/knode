package com.nexustools.knode.mail.common

/**
 * Case-insensitive, order-preserving multi-value RFC 5322 / MIME header collection
 * with header folding (`\r\n `) and unfolding support.
 */
class MimeHeaders(
    initialEntries: List<Pair<String, String>> = emptyList()
) {
    private val orderedEntries = mutableListOf<Pair<String, String>>()

    init {
        for ((k, v) in initialEntries) {
            add(k, v)
        }
    }

    val messageId: String? get() = get("Message-ID")
    val date: String? get() = get("Date")
    val from: String? get() = get("From")
    val to: String? get() = get("To")
    val cc: String? get() = get("Cc")
    val bcc: String? get() = get("Bcc")
    val replyTo: String? get() = get("Reply-To")
    val subject: String? get() = get("Subject")?.let(MimeEncoder::decodeRfc2047Words)
    val inReplyTo: String? get() = get("In-Reply-To")
    val references: String? get() = get("References")
    val mimeVersion: String? get() = get("MIME-Version")
    val contentType: String? get() = get("Content-Type")
    val contentTransferEncoding: String? get() = get("Content-Transfer-Encoding")
    val contentDisposition: String? get() = get("Content-Disposition")
    val contentId: String? get() = get("Content-ID")

    fun get(name: String): String? =
        orderedEntries.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

    fun getAll(name: String): List<String> =
        orderedEntries.filter { it.first.equals(name, ignoreCase = true) }.map { it.second }

    fun set(name: String, value: String): MimeHeaders {
        remove(name)
        orderedEntries.add(name.trim() to value)
        return this
    }

    fun add(name: String, value: String): MimeHeaders {
        orderedEntries.add(name.trim() to value)
        return this
    }

    fun remove(name: String): MimeHeaders {
        orderedEntries.removeAll { it.first.equals(name, ignoreCase = true) }
        return this
    }

    fun contains(name: String): Boolean =
        orderedEntries.any { it.first.equals(name, ignoreCase = true) }

    fun entries(): List<Pair<String, String>> = orderedEntries.toList()

    fun names(): Set<String> = orderedEntries.mapTo(linkedSetOf()) { it.first }

    fun copy(): MimeHeaders = MimeHeaders(orderedEntries)

    fun serialize(): String = buildString {
        for ((name, value) in orderedEntries) {
            append(fold(name, value)).append("\r\n")
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MimeHeaders) return false
        return orderedEntries == other.orderedEntries
    }

    override fun hashCode(): Int = orderedEntries.hashCode()

    companion object {
        fun parse(rawHeaderBlock: String): MimeHeaders {
            val headers = MimeHeaders()
            val normalized = rawHeaderBlock.replace("\r\n", "\n").replace('\r', '\n')
            val logicalLines = mutableListOf<String>()
            for (line in normalized.split('\n')) {
                if (line.isEmpty()) continue
                if ((line[0] == ' ' || line[0] == '\t') && logicalLines.isNotEmpty()) {
                    val lastIdx = logicalLines.size - 1
                    logicalLines[lastIdx] = logicalLines[lastIdx] + " " + line.trimStart(' ', '\t')
                } else {
                    logicalLines.add(line)
                }
            }
            for (line in logicalLines) {
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val name = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trimStart(' ', '\t')
                    headers.add(name, value)
                }
            }
            return headers
        }

        fun unfold(raw: String): String =
            raw.replace(Regex("""\r?\n[ \t]+"""), " ").trim()

        fun fold(name: String, value: String, maxLineLen: Int = 78): String {
            val clean = value.replace("\r", "").replace("\n", " ")
            val full = "$name: $clean"
            if (full.length <= maxLineLen) return full
            val out = StringBuilder()
            var pos = 0
            var firstLine = true
            while (pos < full.length) {
                val limit = if (firstLine) maxLineLen else maxLineLen - 1
                if (full.length - pos <= limit) {
                    if (!firstLine) out.append("\r\n ")
                    out.append(full, pos, full.length)
                    break
                }
                var breakPos = full.lastIndexOf(' ', startIndex = minOf(pos + limit, full.length - 1))
                if (breakPos <= pos + (if (firstLine) name.length + 2 else 1)) {
                    breakPos = pos + limit
                }
                if (!firstLine) out.append("\r\n ")
                out.append(full, pos, breakPos)
                pos = if (breakPos < full.length && full[breakPos] == ' ') breakPos + 1 else breakPos
                firstLine = false
            }
            return out.toString()
        }
    }
}
