package com.nexustools.knode.system.http

import com.nexustools.knode.exception.KNodeException

/**
 * Incremental RFC 9112 / HTTP/1.1 request and response parser and serializer.
 *
 * Handles split TCP reads across start lines, headers, `Content-Length` bodies,
 * `Transfer-Encoding: chunked` framing with chunk extensions and trailers, and
 * close-delimited response bodies (`finishOnEof()`).
 */
class KNodeHttp1WireCodec(
    private val mode: KNodeHttp1Mode,
    private val maxHeaderBytes: Int = DEFAULT_MAX_HEADER_BYTES
) {
    private enum class ParserState {
        START_AND_HEADERS,
        BODY_FIXED_LENGTH,
        BODY_CHUNK_SIZE,
        BODY_CHUNK_DATA,
        BODY_CHUNK_DATA_CRLF,
        BODY_CHUNK_TRAILERS,
        BODY_UNTIL_EOF
    }

    private var state: ParserState = ParserState.START_AND_HEADERS
    private var buffer: ByteArray = ByteArray(0)
    private var readPos: Int = 0
    private var remainingBodyBytes: Long = 0L
    private var currentChunkRemaining: Int = 0
    private var pendingTrailers: MutableList<KNodeHttp1Header> = ArrayList()
    private var currentRequestMethod: String? = null

    fun reset() {
        state = ParserState.START_AND_HEADERS
        buffer = ByteArray(0)
        readPos = 0
        remainingBodyBytes = 0L
        currentChunkRemaining = 0
        pendingTrailers.clear()
        currentRequestMethod = null
    }

    fun feed(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): List<KNodeHttp1ParseEvent> {
        if (offset < 0 || length < 0 || offset + length > chunk.size) {
            throw KNodeException(
                "Invalid HTTP/1.1 feed slice offset=$offset length=$length size=${chunk.size}",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        if (length > 0) {
            appendBytes(chunk, offset, length)
        }

        val events = ArrayList<KNodeHttp1ParseEvent>()
        var progressed = true
        while (progressed) {
            progressed = when (state) {
                ParserState.START_AND_HEADERS -> parseHeaderBlock(events)
                ParserState.BODY_FIXED_LENGTH -> parseFixedLengthBody(events)
                ParserState.BODY_CHUNK_SIZE -> parseChunkSizeLine()
                ParserState.BODY_CHUNK_DATA -> parseChunkData(events)
                ParserState.BODY_CHUNK_DATA_CRLF -> parseChunkDataCrlf()
                ParserState.BODY_CHUNK_TRAILERS -> parseChunkTrailers(events)
                ParserState.BODY_UNTIL_EOF -> parseUntilEofBody(events)
            }
        }
        compactBuffer()
        return events
    }

    fun finishOnEof(): List<KNodeHttp1ParseEvent> {
        val events = ArrayList<KNodeHttp1ParseEvent>()
        if (state == ParserState.BODY_UNTIL_EOF) {
            if (available() > 0) {
                val tail = readBytes(available())
                events.add(KNodeHttp1BodyChunkEvent(tail))
            }
            state = ParserState.START_AND_HEADERS
            events.add(KNodeHttp1MessageCompleteEvent)
            compactBuffer()
            return events
        }
        if (state != ParserState.START_AND_HEADERS || available() > 0) {
            throw KNodeException(
                "Unexpected EOF while parsing HTTP/1.1 message in state $state (unconsumed=${available()})",
                code = "HPE_INVALID_EOF_STATE"
            )
        }
        return events
    }

    private fun parseHeaderBlock(events: MutableList<KNodeHttp1ParseEvent>): Boolean {
        val blockEnd = findHeaderBlockEnd()
        if (blockEnd < 0) {
            if (available() > maxHeaderBytes) {
                throw KNodeException(
                    "HTTP/1.1 header block exceeds limit of $maxHeaderBytes bytes",
                    code = "HPE_HEADER_OVERFLOW"
                )
            }
            return false
        }
        if (blockEnd - readPos > maxHeaderBytes) {
            throw KNodeException(
                "HTTP/1.1 header block exceeds limit of $maxHeaderBytes bytes",
                code = "HPE_HEADER_OVERFLOW"
            )
        }

        val headerBytes = buffer.copyOfRange(readPos, blockEnd)
        readPos = blockEnd

        val rawText = headerBytes.decodeToString().trimEnd('\r', '\n')
        val lines = rawText.split('\n').map { it.trimEnd('\r') }
        if (lines.isEmpty() || lines[0].isEmpty()) {
            throw KNodeException("Empty HTTP/1.1 start line", code = "HPE_INVALID_CONSTANT")
        }

        val headers = parseHeaderLines(lines.subList(1, lines.size))
        val transferEncodingChunked = hasChunkedTransferEncoding(headers)
        val contentLength = resolveContentLength(headers)
        if (transferEncodingChunked && contentLength != null) {
            throw KNodeException(
                "HTTP/1.1 message must not contain both Transfer-Encoding: chunked and Content-Length",
                code = "HPE_UNEXPECTED_CONTENT_LENGTH"
            )
        }

        when (mode) {
            KNodeHttp1Mode.REQUEST -> {
                val parts = lines[0].split(' ')
                if (parts.size != 3 || !parts[2].startsWith("HTTP/")) {
                    throw KNodeException("Invalid HTTP/1.1 request line: '${lines[0]}'", code = "HPE_INVALID_METHOD")
                }
                val head = KNodeHttp1RequestHead(
                    method = parts[0],
                    target = parts[1],
                    httpVersion = parts[2].removePrefix("HTTP/"),
                    headers = headers,
                    isChunked = transferEncodingChunked,
                    contentLength = contentLength
                )
                currentRequestMethod = head.method
                events.add(KNodeHttp1RequestHeadEvent(head))
                transitionAfterHeaders(
                    isBodylessResponse = false,
                    isChunked = transferEncodingChunked,
                    contentLength = contentLength ?: 0L,
                    events = events
                )
            }
            KNodeHttp1Mode.RESPONSE -> {
                val line = lines[0]
                val firstSpace = line.indexOf(' ')
                if (firstSpace <= 0 || !line.startsWith("HTTP/")) {
                    throw KNodeException("Invalid HTTP/1.1 status line: '$line'", code = "HPE_INVALID_VERSION")
                }
                val version = line.substring(5, firstSpace)
                val rest = line.substring(firstSpace + 1).trimStart()
                val secondSpace = rest.indexOf(' ')
                val codeStr = if (secondSpace >= 0) rest.substring(0, secondSpace) else rest
                val reason = if (secondSpace >= 0) rest.substring(secondSpace + 1) else ""
                val statusCode = codeStr.toIntOrNull()
                    ?: throw KNodeException("Invalid HTTP/1.1 status code: '$codeStr'", code = "HPE_INVALID_STATUS")
                if (statusCode !in 100..999) {
                    throw KNodeException("Out-of-range HTTP/1.1 status code: $statusCode", code = "HPE_INVALID_STATUS")
                }
                val head = KNodeHttp1ResponseHead(
                    httpVersion = version,
                    statusCode = statusCode,
                    statusMessage = reason,
                    headers = headers,
                    isChunked = transferEncodingChunked,
                    contentLength = contentLength
                )
                events.add(KNodeHttp1ResponseHeadEvent(head))
                val isInformational = statusCode in 100..199
                val bodyless = isInformational || statusCode == 204 || statusCode == 304 ||
                    currentRequestMethod.equals("HEAD", ignoreCase = true)
                if (bodyless) {
                    if (isInformational) {
                        state = ParserState.START_AND_HEADERS
                    } else {
                        state = ParserState.START_AND_HEADERS
                        events.add(KNodeHttp1MessageCompleteEvent)
                    }
                } else {
                    transitionAfterHeaders(
                        isBodylessResponse = false,
                        isChunked = transferEncodingChunked,
                        contentLength = contentLength,
                        events = events
                    )
                }
            }
        }
        return true
    }

    private fun transitionAfterHeaders(
        isBodylessResponse: Boolean,
        isChunked: Boolean,
        contentLength: Long?,
        events: MutableList<KNodeHttp1ParseEvent>
    ) {
        if (isBodylessResponse) {
            state = ParserState.START_AND_HEADERS
            events.add(KNodeHttp1MessageCompleteEvent)
            return
        }
        when {
            isChunked -> {
                pendingTrailers.clear()
                state = ParserState.BODY_CHUNK_SIZE
            }
            contentLength != null -> {
                if (contentLength == 0L) {
                    state = ParserState.START_AND_HEADERS
                    events.add(KNodeHttp1MessageCompleteEvent)
                } else {
                    remainingBodyBytes = contentLength
                    state = ParserState.BODY_FIXED_LENGTH
                }
            }
            mode == KNodeHttp1Mode.RESPONSE -> {
                state = ParserState.BODY_UNTIL_EOF
            }
            else -> {
                state = ParserState.START_AND_HEADERS
                events.add(KNodeHttp1MessageCompleteEvent)
            }
        }
    }

    private fun parseFixedLengthBody(events: MutableList<KNodeHttp1ParseEvent>): Boolean {
        val avail = available().toLong()
        if (avail <= 0L) return false
        val toRead = minOf(avail, remainingBodyBytes).toInt()
        val data = readBytes(toRead)
        remainingBodyBytes -= toRead
        events.add(KNodeHttp1BodyChunkEvent(data))
        if (remainingBodyBytes == 0L) {
            state = ParserState.START_AND_HEADERS
            events.add(KNodeHttp1MessageCompleteEvent)
            return true
        }
        return false
    }

    private fun parseUntilEofBody(events: MutableList<KNodeHttp1ParseEvent>): Boolean {
        val avail = available()
        if (avail <= 0) return false
        events.add(KNodeHttp1BodyChunkEvent(readBytes(avail)))
        return false
    }

    private fun parseChunkSizeLine(): Boolean {
        val line = readLineOrNull() ?: return false
        val semi = line.indexOf(';')
        val sizeToken = (if (semi >= 0) line.substring(0, semi) else line).trim()
        if (sizeToken.isEmpty()) {
            throw KNodeException("Empty HTTP/1.1 chunk size line", code = "HPE_INVALID_CHUNK_SIZE")
        }
        val chunkSize = sizeToken.toLongOrNull(16)
            ?: throw KNodeException("Invalid HTTP/1.1 hex chunk size: '$sizeToken'", code = "HPE_INVALID_CHUNK_SIZE")
        if (chunkSize < 0L || chunkSize > Int.MAX_VALUE) {
            throw KNodeException("Out-of-range HTTP/1.1 chunk size: $chunkSize", code = "HPE_INVALID_CHUNK_SIZE")
        }
        if (chunkSize == 0L) {
            state = ParserState.BODY_CHUNK_TRAILERS
        } else {
            currentChunkRemaining = chunkSize.toInt()
            state = ParserState.BODY_CHUNK_DATA
        }
        return true
    }

    private fun parseChunkData(events: MutableList<KNodeHttp1ParseEvent>): Boolean {
        val avail = available()
        if (avail <= 0) return false
        val toRead = minOf(avail, currentChunkRemaining)
        events.add(KNodeHttp1BodyChunkEvent(readBytes(toRead)))
        currentChunkRemaining -= toRead
        if (currentChunkRemaining == 0) {
            state = ParserState.BODY_CHUNK_DATA_CRLF
            return true
        }
        return false
    }

    private fun parseChunkDataCrlf(): Boolean {
        val avail = available()
        if (avail == 0) return false
        if (buffer[readPos] == '\r'.code.toByte()) {
            if (avail < 2) return false
            if (buffer[readPos + 1] != '\n'.code.toByte()) {
                throw KNodeException("Expected LF after CR at end of HTTP/1.1 chunk", code = "HPE_INVALID_CONSTANT")
            }
            readPos += 2
        } else if (buffer[readPos] == '\n'.code.toByte()) {
            readPos += 1
        } else {
            throw KNodeException("Expected CRLF after HTTP/1.1 chunk payload", code = "HPE_INVALID_CONSTANT")
        }
        state = ParserState.BODY_CHUNK_SIZE
        return true
    }

    private fun parseChunkTrailers(events: MutableList<KNodeHttp1ParseEvent>): Boolean {
        while (true) {
            val line = readLineOrNull() ?: return false
            if (line.isEmpty()) {
                if (pendingTrailers.isNotEmpty()) {
                    events.add(KNodeHttp1TrailersEvent(pendingTrailers.toList()))
                    pendingTrailers.clear()
                }
                state = ParserState.START_AND_HEADERS
                events.add(KNodeHttp1MessageCompleteEvent)
                return true
            }
            val colon = line.indexOf(':')
            if (colon <= 0) {
                throw KNodeException("Malformed HTTP/1.1 trailer line: '$line'", code = "HPE_INVALID_HEADER_TOKEN")
            }
            val name = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            pendingTrailers.add(KNodeHttp1Header(name, value))
        }
    }

    private fun findHeaderBlockEnd(): Int {
        var i = readPos
        val limit = buffer.size
        while (i < limit) {
            if (buffer[i] == '\n'.code.toByte()) {
                if (i + 1 < limit && buffer[i + 1] == '\n'.code.toByte()) {
                    return i + 2
                }
                if (i + 2 < limit &&
                    buffer[i + 1] == '\r'.code.toByte() &&
                    buffer[i + 2] == '\n'.code.toByte()
                ) {
                    return i + 3
                }
            }
            i++
        }
        return -1
    }

    private fun readLineOrNull(): String? {
        var i = readPos
        val limit = buffer.size
        while (i < limit) {
            if (buffer[i] == '\n'.code.toByte()) {
                val end = if (i > readPos && buffer[i - 1] == '\r'.code.toByte()) i - 1 else i
                val text = buffer.copyOfRange(readPos, end).decodeToString()
                readPos = i + 1
                return text
            }
            i++
        }
        return null
    }

    private fun parseHeaderLines(lines: List<String>): List<KNodeHttp1Header> {
        val result = ArrayList<KNodeHttp1Header>(lines.size)
        for (line in lines) {
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) {
                throw KNodeException("Malformed HTTP/1.1 header line: '$line'", code = "HPE_INVALID_HEADER_TOKEN")
            }
            val name = line.substring(0, colon)
            if (name.any { it == ' ' || it == '\t' }) {
                throw KNodeException("Invalid whitespace in HTTP/1.1 header name: '$name'", code = "HPE_INVALID_HEADER_TOKEN")
            }
            val value = line.substring(colon + 1).trim()
            result.add(KNodeHttp1Header(name, value))
        }
        return result
    }

    private fun hasChunkedTransferEncoding(headers: List<KNodeHttp1Header>): Boolean {
        return headers.any { header ->
            header.name.equals("Transfer-Encoding", ignoreCase = true) &&
                header.value.split(',').any { it.trim().equals("chunked", ignoreCase = true) }
        }
    }

    private fun resolveContentLength(headers: List<KNodeHttp1Header>): Long? {
        var resolved: Long? = null
        for (header in headers) {
            if (!header.name.equals("Content-Length", ignoreCase = true)) continue
            val parsed = header.value.trim().toLongOrNull()
                ?: throw KNodeException(
                    "Invalid Content-Length header value: '${header.value}'",
                    code = "HPE_INVALID_CONTENT_LENGTH"
                )
            if (parsed < 0L) {
                throw KNodeException("Negative Content-Length: $parsed", code = "HPE_INVALID_CONTENT_LENGTH")
            }
            if (resolved != null && resolved != parsed) {
                throw KNodeException(
                    "Conflicting Content-Length headers: $resolved vs $parsed",
                    code = "HPE_INVALID_CONTENT_LENGTH"
                )
            }
            resolved = parsed
        }
        return resolved
    }

    private fun available(): Int = buffer.size - readPos

    private fun readBytes(count: Int): ByteArray {
        val slice = buffer.copyOfRange(readPos, readPos + count)
        readPos += count
        return slice
    }

    private fun appendBytes(chunk: ByteArray, offset: Int, length: Int) {
        val remaining = available()
        val next = ByteArray(remaining + length)
        if (remaining > 0) {
            buffer.copyInto(next, destinationOffset = 0, startIndex = readPos, endIndex = buffer.size)
        }
        chunk.copyInto(next, destinationOffset = remaining, startIndex = offset, endIndex = offset + length)
        buffer = next
        readPos = 0
    }

    private fun compactBuffer() {
        if (readPos == 0) return
        if (readPos >= buffer.size) {
            buffer = ByteArray(0)
            readPos = 0
        } else if (readPos > 4096) {
            buffer = buffer.copyOfRange(readPos, buffer.size)
            readPos = 0
        }
    }

    companion object {
        const val DEFAULT_MAX_HEADER_BYTES: Int = 64 * 1024

        fun serializeRequest(
            method: String,
            target: String,
            headers: List<KNodeHttp1Header>,
            httpVersion: String = "1.1"
        ): ByteArray {
            validateHeaderToken(method, "method")
            validateHeaderValue(target, "target")
            validateHeaderValue(httpVersion, "httpVersion")
            return buildString {
                append(method).append(' ').append(target).append(" HTTP/").append(httpVersion).append("\r\n")
                appendHeaders(headers)
                append("\r\n")
            }.encodeToByteArray()
        }

        fun serializeResponse(
            statusCode: Int,
            statusMessage: String,
            headers: List<KNodeHttp1Header>,
            httpVersion: String = "1.1"
        ): ByteArray {
            if (statusCode !in 100..999) {
                throw KNodeException("Invalid HTTP/1.1 status code: $statusCode", code = "ERR_HTTP_INVALID_STATUS_CODE")
            }
            validateHeaderValue(statusMessage, "statusMessage")
            validateHeaderValue(httpVersion, "httpVersion")
            return buildString {
                append("HTTP/").append(httpVersion).append(' ').append(statusCode).append(' ')
                    .append(statusMessage).append("\r\n")
                appendHeaders(headers)
                append("\r\n")
            }.encodeToByteArray()
        }

        fun serializeChunk(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): ByteArray {
            if (offset < 0 || length < 0 || offset + length > data.size) {
                throw KNodeException(
                    "Invalid HTTP/1.1 chunk slice offset=$offset length=$length size=${data.size}",
                    code = "ERR_OUT_OF_RANGE"
                )
            }
            if (length == 0) {
                return serializeFinalChunk()
            }
            val header = "${length.toString(16)}\r\n".encodeToByteArray()
            val out = ByteArray(header.size + length + 2)
            header.copyInto(out, destinationOffset = 0)
            data.copyInto(out, destinationOffset = header.size, startIndex = offset, endIndex = offset + length)
            out[header.size + length] = '\r'.code.toByte()
            out[header.size + length + 1] = '\n'.code.toByte()
            return out
        }

        fun serializeFinalChunk(trailers: List<KNodeHttp1Header> = emptyList()): ByteArray {
            if (trailers.isEmpty()) {
                return "0\r\n\r\n".encodeToByteArray()
            }
            return buildString {
                append("0\r\n")
                appendHeaders(trailers)
                append("\r\n")
            }.encodeToByteArray()
        }

        private fun StringBuilder.appendHeaders(headers: List<KNodeHttp1Header>) {
            for (header in headers) {
                validateHeaderToken(header.name, "header name")
                validateHeaderValue(header.value, "header value '${header.name}'")
                append(header.name).append(": ").append(header.value).append("\r\n")
            }
        }

        private fun validateHeaderToken(value: String, label: String) {
            if (value.isEmpty() || value.any { it == '\r' || it == '\n' || it == '\u0000' || it == ':' || it == ' ' }) {
                throw KNodeException("Invalid characters in HTTP/1.1 $label: '$value'", code = "ERR_INVALID_HTTP_TOKEN")
            }
        }

        private fun validateHeaderValue(value: String, label: String) {
            if (value.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                throw KNodeException("Invalid CR/LF/NUL in HTTP/1.1 $label", code = "ERR_INVALID_CHAR")
            }
        }
    }
}
