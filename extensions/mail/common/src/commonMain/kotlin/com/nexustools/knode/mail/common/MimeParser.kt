package com.nexustools.knode.mail.common

/**
 * Streaming-friendly RFC 5322 & MIME multipart parser converting raw bytes/text into
 * a structured [MailMessage] and recursive [MimePart] tree.
 */
object MimeParser {
    fun parse(raw: ByteArray): MailMessage {
        val rootPart = parsePart(raw)
        val headers = rootPart.headers

        val from = headers.from?.let { runOrNull { MailAddress.parse(it) } }
        val to = headers.to?.let { runOrNull { MailAddress.parseList(it) } } ?: emptyList()
        val cc = headers.cc?.let { runOrNull { MailAddress.parseList(it) } } ?: emptyList()
        val bcc = headers.bcc?.let { runOrNull { MailAddress.parseList(it) } } ?: emptyList()
        val replyTo = headers.replyTo?.let { runOrNull { MailAddress.parse(it) } }
        val subject = headers.subject ?: ""
        val messageId = headers.messageId
        val date = headers.date
        val inReplyTo = headers.inReplyTo
        val references = headers.references
            ?.split(Regex("\\s+"))
            ?.filter { it.isNotEmpty() }
            ?: emptyList()

        var textBody: String? = null
        var htmlBody: String? = null
        val attachments = mutableListOf<MailAttachment>()
        val inlineResources = mutableListOf<MailAttachment>()

        fun collectLeaves(part: MimePart) {
            if (part.isMultipart) {
                for (child in part.parts) collectLeaves(child)
                return
            }
            val disp = part.disposition?.lowercase()
            val isAtt = disp == "attachment" || (part.filename != null && disp != "inline" && !part.contentType.type.equals("text", true))
            val isInline = disp == "inline" || (part.contentId != null && !part.contentType.type.equals("text", true))
            if (isAtt) {
                attachments.add(
                    MailAttachment(
                        filename = part.filename ?: "attachment.bin",
                        contentType = part.contentType.mediaType,
                        content = part.bodyBytes,
                        contentId = part.contentId,
                        disposition = "attachment"
                    )
                )
            } else if (isInline && part.contentId != null) {
                inlineResources.add(
                    MailAttachment(
                        filename = part.filename ?: "inline.bin",
                        contentType = part.contentType.mediaType,
                        content = part.bodyBytes,
                        contentId = part.contentId,
                        disposition = "inline"
                    )
                )
            } else if (part.contentType.mediaType == "text/plain" && textBody == null) {
                textBody = part.bodyText ?: part.bodyBytes.decodeToString()
            } else if (part.contentType.mediaType == "text/html" && htmlBody == null) {
                htmlBody = part.bodyText ?: part.bodyBytes.decodeToString()
            } else if (part.filename != null) {
                attachments.add(
                    MailAttachment(
                        filename = part.filename,
                        contentType = part.contentType.mediaType,
                        content = part.bodyBytes,
                        contentId = part.contentId,
                        disposition = disp ?: "attachment"
                    )
                )
            }
        }

        collectLeaves(rootPart)

        return MailMessage(
            from = from,
            to = to,
            cc = cc,
            bcc = bcc,
            replyTo = replyTo,
            subject = subject,
            messageId = messageId,
            date = date,
            inReplyTo = inReplyTo,
            references = references,
            textBody = textBody,
            htmlBody = htmlBody,
            attachments = attachments,
            inlineResources = inlineResources,
            headers = headers,
            parts = if (rootPart.isMultipart) rootPart.parts else listOf(rootPart),
            rawBytes = raw.copyOf()
        )
    }

    fun parse(raw: String): MailMessage = parse(raw.encodeToByteArray())

    fun parsePart(raw: ByteArray): MimePart {
        val (headerBytes, bodyBytes) = splitHeaderAndBody(raw)
        val headerStr = headerBytes.decodeToString()
        val headers = MimeHeaders.parse(headerStr)
        val contentType = MimeContentType.parse(headers.contentType)
        val transferEncoding = headers.contentTransferEncoding?.trim()?.lowercase() ?: "7bit"
        val dispHeader = headers.contentDisposition
        val dispParsed = dispHeader?.let { MimeContentType.parse("disposition/$it") }
        val disposition = dispHeader?.substringBefore(';')?.trim()?.lowercase()
        val filename = dispParsed?.parameters?.get("filename") ?: contentType.name
        val contentId = headers.contentId?.trim()?.removePrefix("<")?.removeSuffix(">")

        val boundary = contentType.boundary
        if (contentType.isMultipart && !boundary.isNullOrEmpty()) {
            val childPayloads = splitMultipartBody(bodyBytes, boundary)
            val childParts = childPayloads.map(::parsePart)
            return MimePart(
                headers = headers,
                contentType = contentType,
                bodyBytes = ByteArray(0),
                bodyText = null,
                parts = childParts,
                filename = filename,
                disposition = disposition,
                contentId = contentId
            )
        }

        val decodedBytes = when (transferEncoding) {
            "base64" -> MimeEncoder.decodeBase64Mime(bodyBytes.decodeToString())
            "quoted-printable" -> MimeEncoder.decodeQuotedPrintable(bodyBytes.decodeToString())
            else -> bodyBytes
        }
        val bodyText = if (contentType.type.equals("text", ignoreCase = true)) {
            decodeTextWithCharset(decodedBytes, contentType.charset)
        } else {
            null
        }

        return MimePart(
            headers = headers,
            contentType = contentType,
            bodyBytes = decodedBytes,
            bodyText = bodyText,
            parts = emptyList(),
            filename = filename,
            disposition = disposition,
            contentId = contentId
        )
    }

    private fun splitHeaderAndBody(raw: ByteArray): Pair<ByteArray, ByteArray> {
        var i = 0
        while (i < raw.size) {
            if (i + 3 < raw.size &&
                raw[i] == '\r'.code.toByte() && raw[i + 1] == '\n'.code.toByte() &&
                raw[i + 2] == '\r'.code.toByte() && raw[i + 3] == '\n'.code.toByte()
            ) {
                return raw.copyOfRange(0, i) to raw.copyOfRange(i + 4, raw.size)
            }
            if (i + 1 < raw.size &&
                raw[i] == '\n'.code.toByte() && raw[i + 1] == '\n'.code.toByte()
            ) {
                return raw.copyOfRange(0, i) to raw.copyOfRange(i + 2, raw.size)
            }
            i++
        }
        return raw to ByteArray(0)
    }

    private fun splitMultipartBody(bodyBytes: ByteArray, boundary: String): List<ByteArray> {
        val text = buildString(bodyBytes.size) {
            for (b in bodyBytes) append((b.toInt() and 0xFF).toChar())
        }
        val dashBoundary = "--$boundary"
        val endBoundary = "--$boundary--"
        val parts = mutableListOf<ByteArray>()
        val lines = text.split('\n')
        var inPart = false
        val current = StringBuilder()
        for (rawLine in lines) {
            val line = rawLine.trimEnd('\r')
            if (line == endBoundary) {
                if (inPart) {
                    val str = current.toString()
                    parts.add(ByteArray(str.length) { i -> str[i].code.toByte() })
                    current.clear()
                }
                break
            } else if (line == dashBoundary) {
                if (inPart) {
                    val str = current.toString()
                    parts.add(ByteArray(str.length) { i -> str[i].code.toByte() })
                    current.clear()
                }
                inPart = true
            } else if (inPart) {
                if (current.isNotEmpty()) current.append("\r\n")
                current.append(line)
            }
        }
        return parts
    }

    private fun decodeTextWithCharset(bytes: ByteArray, charset: String?): String {
        val norm = charset?.trim()?.lowercase() ?: "utf-8"
        return when (norm) {
            "iso-8859-1", "latin1", "latin-1" -> buildString(bytes.size) {
                for (b in bytes) append((b.toInt() and 0xFF).toChar())
            }
            else -> bytes.decodeToString()
        }
    }

    private inline fun <T> runOrNull(block: () -> T): T? = try {
        block()
    } catch (_: MailException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
