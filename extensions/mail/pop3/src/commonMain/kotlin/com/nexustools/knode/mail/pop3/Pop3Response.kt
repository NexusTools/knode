package com.nexustools.knode.mail.pop3

import com.nexustools.knode.mail.common.MailException

/**
 * Represents a single-line or multi-line POP3 server response (`+OK` / `-ERR`)
 * as specified in RFC 1939.
 */
class Pop3Response(
    val isOk: Boolean,
    val statusText: String,
    val lines: List<String> = emptyList(),
    val rawBody: ByteArray = ByteArray(0)
) {
    /**
     * Extracts an RFC 1939 section 7 APOP timestamp challenge token (e.g. `<1896.697170952@dbc.mtview.ca.us>`)
     * from the server greeting status text, or `null` if none is present.
     */
    fun extractApopTimestamp(): String? {
        val start = statusText.indexOf('<')
        if (start < 0) return null
        val end = statusText.indexOf('>', start + 1)
        if (end <= start + 1) return null
        val candidate = statusText.substring(start, end + 1)
        if (!candidate.contains('@')) return null
        if (candidate.any { it.isWhitespace() }) return null
        return candidate
    }

    /** Formats the status line without multi-line body. */
    fun formatStatusLine(): String =
        if (statusText.isEmpty()) {
            if (isOk) "+OK\r\n" else "-ERR\r\n"
        } else {
            "${if (isOk) "+OK" else "-ERR"} $statusText\r\n"
        }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is Pop3Response) return false
        return isOk == other.isOk &&
            statusText == other.statusText &&
            lines == other.lines &&
            rawBody.contentEquals(other.rawBody)
    }

    override fun hashCode(): Int {
        var result = isOk.hashCode()
        result = 31 * result + statusText.hashCode()
        result = 31 * result + lines.hashCode()
        result = 31 * result + rawBody.contentHashCode()
        return result
    }

    override fun toString(): String =
        "Pop3Response(isOk=$isOk, statusText=$statusText, lines=${lines.size}, bodyBytes=${rawBody.size})"

    companion object {
        fun ok(
            statusText: String = "",
            lines: List<String> = emptyList(),
            rawBody: ByteArray = ByteArray(0)
        ): Pop3Response = Pop3Response(true, statusText, lines, rawBody)

        fun err(statusText: String): Pop3Response = Pop3Response(false, statusText)

        fun parseStatusLine(line: String): Pop3Response {
            val trimmed = line.trimEnd('\r', '\n')
            return when {
                trimmed == "+OK" -> Pop3Response(true, "")
                trimmed.startsWith("+OK ") -> Pop3Response(true, trimmed.substring(4))
                trimmed == "-ERR" -> Pop3Response(false, "")
                trimmed.startsWith("-ERR ") -> Pop3Response(false, trimmed.substring(5))
                else -> throw MailException("Malformed POP3 status line: $trimmed")
            }
        }
    }
}
