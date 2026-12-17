package com.nexustools.knode.mail.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.loop.KNodeEventLoop
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.incrementAndFetch

/**
 * RFC 5322 / RFC 2045–2047 MIME encoder supporting Base64 (76-char line wrapping),
 * Quoted-Printable, RFC 2047 encoded words (`=?UTF-8?B?...?=` & `=?UTF-8?Q?...?=`),
 * CRLF normalization, multipart boundaries, inline resources, and attachments.
 */
@OptIn(ExperimentalAtomicApi::class)
object MimeEncoder {
    private const val HEX_UPPER = "0123456789ABCDEF"
    private val DAY_NAMES = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val MONTH_NAMES = arrayOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val boundaryCounter = AtomicLong(0L)

    fun encodeBase64Mime(bytes: ByteArray, lineLength: Int = 76): String {
        if (bytes.isEmpty()) return ""
        val rawB64 = KNodeBuffer.wrap(bytes).toString(KNodeBufferEncoding.BASE64)
        if (lineLength <= 0 || rawB64.length <= lineLength) return rawB64
        val sb = StringBuilder(rawB64.length + (rawB64.length / lineLength) * 2)
        var i = 0
        while (i < rawB64.length) {
            if (i > 0) sb.append("\r\n")
            val end = minOf(i + lineLength, rawB64.length)
            sb.append(rawB64, i, end)
            i = end
        }
        return sb.toString()
    }

    fun decodeBase64Mime(text: String): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        return KNodeBuffer.from(text, KNodeBufferEncoding.BASE64).toByteArray()
    }

    fun encodeQuotedPrintable(bytes: ByteArray, isHeader: Boolean = false): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder(bytes.size + bytes.size / 4)
        var lineLen = 0
        val maxLen = 76

        fun appendToken(token: String) {
            if (!isHeader && lineLen + token.length >= maxLen) {
                sb.append("=\r\n")
                lineLen = 0
            }
            sb.append(token)
            lineLen += token.length
        }

        var i = 0
        while (i < bytes.size) {
            val b = bytes[i].toInt() and 0xFF
            if (!isHeader && b == '\r'.code && i + 1 < bytes.size && (bytes[i + 1].toInt() and 0xFF) == '\n'.code) {
                sb.append("\r\n")
                lineLen = 0
                i += 2
                continue
            }
            if (!isHeader && b == '\n'.code) {
                sb.append("\r\n")
                lineLen = 0
                i++
                continue
            }
            if (isHeader && b == ' '.code) {
                appendToken("_")
                i++
                continue
            }
            val nextIsLineEnd = !isHeader && (
                i + 1 >= bytes.size ||
                    (bytes[i + 1].toInt() and 0xFF) == '\r'.code ||
                    (bytes[i + 1].toInt() and 0xFF) == '\n'.code
                )
            val mustEncode = when {
                b == '='.code -> true
                isHeader && (b == '?'.code || b == '_'.code) -> true
                (b == ' '.code || b == '\t'.code) -> nextIsLineEnd
                b < 32 || b > 126 -> true
                else -> false
            }
            if (mustEncode) {
                appendToken("=${HEX_UPPER[b ushr 4]}${HEX_UPPER[b and 0x0F]}")
            } else {
                appendToken(b.toChar().toString())
            }
            i++
        }
        return sb.toString()
    }

    fun decodeQuotedPrintable(text: String): ByteArray {
        val out = mutableListOf<Byte>()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '=') {
                if (i + 2 < text.length && text[i + 1] == '\r' && text[i + 2] == '\n') {
                    i += 3
                    continue
                }
                if (i + 1 < text.length && (text[i + 1] == '\n' || text[i + 1] == '\r')) {
                    i += 2
                    continue
                }
                if (i + 2 < text.length) {
                    val hi = text[i + 1].digitToIntOrNull(16)
                    val lo = text[i + 2].digitToIntOrNull(16)
                    if (hi != null && lo != null) {
                        out.add(((hi shl 4) or lo).toByte())
                        i += 3
                        continue
                    }
                }
            }
            out.add(ch.code.toByte())
            i++
        }
        return out.toByteArray()
    }

    fun encodeRfc2047Word(text: String, preferBase64: Boolean = true): String {
        if (text.isEmpty() || text.all { it.code in 32..126 && !text.contains("=?") }) {
            return text
        }
        val bytes = text.encodeToByteArray()
        if (preferBase64) {
            // Split into chunks of at most 45 raw bytes (60 base64 chars -> 72 total chars with =?UTF-8?B?...?=)
            val maxRawPerWord = 42
            if (bytes.size <= maxRawPerWord) {
                val b64 = KNodeBuffer.wrap(bytes).toString(KNodeBufferEncoding.BASE64)
                return "=?UTF-8?B?$b64?="
            }
            val parts = mutableListOf<String>()
            var pos = 0
            while (pos < bytes.size) {
                var end = minOf(pos + maxRawPerWord, bytes.size)
                // Avoid splitting a multi-byte UTF-8 sequence (continuation bytes 10xxxxxx)
                while (end < bytes.size && end > pos && (bytes[end].toInt() and 0xC0) == 0x80) {
                    end--
                }
                if (end == pos) end = minOf(pos + maxRawPerWord, bytes.size)
                val slice = bytes.copyOfRange(pos, end)
                val b64 = KNodeBuffer.wrap(slice).toString(KNodeBufferEncoding.BASE64)
                parts.add("=?UTF-8?B?$b64?=")
                pos = end
            }
            return parts.joinToString(" ")
        } else {
            val qp = encodeQuotedPrintable(bytes, isHeader = true)
            return "=?UTF-8?Q?$qp?="
        }
    }

    fun decodeRfc2047Words(text: String): String {
        if (!text.contains("=?")) return text
        // Collapse linear whitespace between consecutive encoded-words per RFC 2047 §6.2
        val normalized = text.replace(Regex("""\?=([ \t\r\n]+)=\?"""), "?==?")
        val regex = Regex("""=\?([^?]+)\?([bBqQ])\?([^?]*)\?=""")
        val sb = StringBuilder(normalized.length)
        var lastEnd = 0
        for (match in regex.findAll(normalized)) {
            sb.append(normalized, lastEnd, match.range.first)
            val charset = match.groupValues[1].trim().uppercase()
            val encoding = match.groupValues[2].uppercase()
            val payload = match.groupValues[3]
            val decodedBytes = when (encoding) {
                "B" -> decodeBase64Mime(payload)
                "Q" -> decodeQuotedPrintable(payload.replace('_', ' '))
                else -> payload.encodeToByteArray()
            }
            val decodedText = when (charset) {
                "ISO-8859-1", "LATIN1", "US-ASCII" ->
                    buildString(decodedBytes.size) {
                        for (b in decodedBytes) append((b.toInt() and 0xFF).toChar())
                    }
                else -> decodedBytes.decodeToString()
            }
            sb.append(decodedText)
            lastEnd = match.range.last + 1
        }
        sb.append(normalized, lastEnd, normalized.length)
        return sb.toString()
    }

    fun normalizeCrlf(text: String): String {
        if (text.isEmpty()) return ""
        val sb = StringBuilder(text.length + 16)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\r') {
                sb.append("\r\n")
                if (i + 1 < text.length && text[i + 1] == '\n') i++
            } else if (ch == '\n') {
                sb.append("\r\n")
            } else {
                sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    fun generateBoundary(prefix: String = "----=_KNodePart"): String {
        val next = boundaryCounter.incrementAndFetch()
        val suffix = next.toString(16).padStart(8, '0')
        return "${prefix}_$suffix"
    }

    internal fun formatRfc5322UtcDate(epochMillis: Long): String {
        val totalSeconds = floorDiv(epochMillis, 1000L)
        val second = floorMod(totalSeconds, 60L).toInt()
        val totalMinutes = floorDiv(totalSeconds, 60L)
        val minute = floorMod(totalMinutes, 60L).toInt()
        val totalHours = floorDiv(totalMinutes, 60L)
        val hour = floorMod(totalHours, 24L).toInt()
        val daysSinceEpoch = floorDiv(totalHours, 24L)
        val dowIdx = floorMod(daysSinceEpoch + 4L, 7L).toInt()
        val (year, month, day) = civilFromDays(daysSinceEpoch)
        return buildString(31) {
            append(DAY_NAMES[dowIdx])
            append(", ")
            append(day.toString().padStart(2, '0'))
            append(' ')
            append(MONTH_NAMES[month - 1])
            append(' ')
            append(year.toString().padStart(4, '0'))
            append(' ')
            append(hour.toString().padStart(2, '0'))
            append(':')
            append(minute.toString().padStart(2, '0'))
            append(':')
            append(second.toString().padStart(2, '0'))
            append(" +0000")
        }
    }

    private fun civilFromDays(zInput: Long): Triple<Int, Int, Int> {
        val z = zInput + 719_468L
        val era = floorDiv(z, 146_097L)
        val doe = (z - era * 146_097L).toInt()
        val yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365
        val y = yoe + era.toInt() * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = mp + if (mp < 10) 3 else -9
        val finalY = y + if (m <= 2) 1 else 0
        return Triple(finalY, m, d)
    }

    private fun floorDiv(a: Long, b: Long): Long {
        val q = a / b
        return if ((a xor b) < 0 && q * b != a) q - 1 else q
    }

    private fun floorMod(a: Long, b: Long): Long = a - floorDiv(a, b) * b

    fun encode(message: MailMessage): ByteArray {
        val headers = message.headers.copy()
        message.from?.let { headers.set("From", it.format()) }
        if (message.to.isNotEmpty()) {
            headers.set("To", message.to.joinToString(", ") { it.format() })
        }
        if (message.cc.isNotEmpty()) {
            headers.set("Cc", message.cc.joinToString(", ") { it.format() })
        }
        // Per RFC 5322, Bcc is omitted from serialized message headers by default
        headers.remove("Bcc")
        message.replyTo?.let { headers.set("Reply-To", it.format()) }
        if (message.subject.isNotEmpty() || !headers.contains("Subject")) {
            headers.set("Subject", encodeRfc2047Word(message.subject))
        }
        val msgId = message.messageId ?: headers.messageId ?: "<knode-${boundaryCounter.incrementAndFetch()}@${message.from?.domain?.ifEmpty { "localhost" } ?: "localhost"}>"
        headers.set("Message-ID", msgId)
        val dateVal = message.date ?: headers.date ?: formatRfc5322UtcDate(KNodeEventLoop.default.hook.currentTimeMillis())
        headers.set("Date", dateVal)
        message.inReplyTo?.let { headers.set("In-Reply-To", it) }
        if (message.references.isNotEmpty()) {
            headers.set("References", message.references.joinToString(" "))
        }
        headers.set("MIME-Version", "1.0")

        val bodyPart = buildBodyEntity(message)
        for ((k, v) in bodyPart.headers.entries()) {
            headers.set(k, v)
        }
        val rawBodyBytes = serializeBodyOnly(bodyPart)
        val headerBytes = (headers.serialize() + "\r\n").encodeToByteArray()
        return headerBytes + rawBodyBytes
    }

    private fun buildBodyEntity(message: MailMessage): MimePart {
        val textPart = message.textBody?.let { text ->
            buildLeafTextPart("plain", text)
        }
        val htmlPart = message.htmlBody?.let { html ->
            buildLeafTextPart("html", html)
        }

        val alternativeOrLeaf: MimePart = when {
            textPart != null && htmlPart != null -> {
                val altBoundary = generateBoundary("----=_KNodeAlt")
                val h = MimeHeaders().set("Content-Type", "multipart/alternative; boundary=\"$altBoundary\"")
                MimePart(
                    headers = h,
                    contentType = MimeContentType("multipart", "alternative", mapOf("boundary" to altBoundary)),
                    parts = listOf(textPart, htmlPart)
                )
            }
            htmlPart != null -> htmlPart
            textPart != null -> textPart
            else -> buildLeafTextPart("plain", "")
        }

        val withInline: MimePart = if (message.inlineResources.isNotEmpty()) {
            val relBoundary = generateBoundary("----=_KNodeRel")
            val h = MimeHeaders().set("Content-Type", "multipart/related; boundary=\"$relBoundary\"")
            val children = mutableListOf(alternativeOrLeaf)
            for (res in message.inlineResources) {
                children.add(buildAttachmentPart(res))
            }
            MimePart(
                headers = h,
                contentType = MimeContentType("multipart", "related", mapOf("boundary" to relBoundary)),
                parts = children
            )
        } else {
            alternativeOrLeaf
        }

        return if (message.attachments.isNotEmpty()) {
            val mixBoundary = generateBoundary("----=_KNodeMix")
            val h = MimeHeaders().set("Content-Type", "multipart/mixed; boundary=\"$mixBoundary\"")
            val children = mutableListOf(withInline)
            for (att in message.attachments) {
                children.add(buildAttachmentPart(att))
            }
            MimePart(
                headers = h,
                contentType = MimeContentType("multipart", "mixed", mapOf("boundary" to mixBoundary)),
                parts = children
            )
        } else {
            withInline
        }
    }

    private fun buildLeafTextPart(subtype: String, text: String): MimePart {
        val normText = normalizeCrlf(text)
        val rawBytes = normText.encodeToByteArray()
        val hasNonAscii = rawBytes.any { (it.toInt() and 0x80) != 0 }
        val h = MimeHeaders()
            .set("Content-Type", "text/$subtype; charset=utf-8")
            .set("Content-Transfer-Encoding", if (hasNonAscii) "quoted-printable" else "7bit")
        val bodyBytes = if (hasNonAscii) {
            encodeQuotedPrintable(rawBytes).encodeToByteArray()
        } else {
            rawBytes
        }
        return MimePart(
            headers = h,
            contentType = MimeContentType("text", subtype, mapOf("charset" to "utf-8")),
            bodyBytes = bodyBytes,
            bodyText = normText
        )
    }

    private fun buildAttachmentPart(att: MailAttachment): MimePart {
        val ct = MimeContentType.parse(att.contentType)
        val params = ct.parameters.toMutableMap()
        params["name"] = att.filename
        val updatedCt = ct.copy(parameters = params)
        val h = MimeHeaders()
            .set("Content-Type", updatedCt.format())
            .set("Content-Transfer-Encoding", "base64")
            .set("Content-Disposition", "${att.disposition}; filename=\"${att.filename.replace("\"", "\\\"")}\"")
        if (!att.contentId.isNullOrBlank()) {
            val cid = att.contentId.trim()
            val wrappedCid = if (cid.startsWith("<") && cid.endsWith(">")) cid else "<$cid>"
            h.set("Content-ID", wrappedCid)
        }
        val b64 = encodeBase64Mime(att.content).encodeToByteArray()
        return MimePart(
            headers = h,
            contentType = updatedCt,
            bodyBytes = b64,
            filename = att.filename,
            disposition = att.disposition,
            contentId = att.contentId?.removePrefix("<")?.removeSuffix(">")
        )
    }

    private fun serializeBodyOnly(part: MimePart): ByteArray {
        val boundary = part.contentType.boundary
        if (part.contentType.isMultipart && !boundary.isNullOrEmpty()) {
            val out = mutableListOf<Byte>()
            fun appendStr(s: String) {
                for (b in s.encodeToByteArray()) out.add(b)
            }
            for (child in part.parts) {
                appendStr("--$boundary\r\n")
                appendStr(child.headers.serialize())
                appendStr("\r\n")
                val childBody = serializeBodyOnly(child)
                for (b in childBody) out.add(b)
                appendStr("\r\n")
            }
            appendStr("--$boundary--\r\n")
            return out.toByteArray()
        }
        return part.bodyBytes
    }
}
