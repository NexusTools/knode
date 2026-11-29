package com.nexustools.knode.system.http

import com.nexustools.knode.exception.KNodeException

/**
 * RFC 9113 HTTP/2 binary frame codec and HPACK header block engine.
 *
 * Handles incremental frame decoding, `PADDED`/`PRIORITY` unwrapping, `CONTINUATION`
 * header-block assembly, HPACK dynamic table synchronization on `SETTINGS`, and
 * RFC-compliant frame serialization.
 */
class KNodeHttp2WireEngine(
    initialLocalSettings: KNodeHttp2Settings = KNodeHttp2Settings(),
    initialRemoteSettings: KNodeHttp2Settings = KNodeHttp2Settings()
) {
    var localSettings: KNodeHttp2Settings = initialLocalSettings
        private set
    var remoteSettings: KNodeHttp2Settings = initialRemoteSettings
        private set

    val hpackEncoder: KNodeHttp2HpackCodec = KNodeHttp2HpackCodec(initialRemoteSettings.headerTableSize)
    val hpackDecoder: KNodeHttp2HpackCodec = KNodeHttp2HpackCodec(initialLocalSettings.headerTableSize)

    private var rxBuffer: ByteArray = ByteArray(0)
    private var rxPos: Int = 0

    private var pendingHeaderBlockStreamId: Int = -1
    private var pendingHeaderIsPushPromise: Boolean = false
    private var pendingPromisedStreamId: Int = 0
    private var pendingEndStream: Boolean = false
    private var pendingExclusive: Boolean = false
    private var pendingStreamDependency: Int = 0
    private var pendingWeight: Int = 16
    private var pendingHeaderFragment: ByteArray = ByteArray(0)

    fun reset() {
        rxBuffer = ByteArray(0)
        rxPos = 0
        clearPendingContinuation()
    }

    fun feedFrames(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): List<KNodeHttp2Frame> {
        if (offset < 0 || length < 0 || offset + length > chunk.size) {
            throw KNodeException(
                "Invalid HTTP/2 frame feed slice offset=$offset length=$length size=${chunk.size}",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        if (length > 0) {
            appendRx(chunk, offset, length)
        }

        val frames = ArrayList<KNodeHttp2Frame>()
        while (availableRx() >= 9) {
            val payloadLen = ((rxBuffer[rxPos].toInt() and 0xFF) shl 16) or
                ((rxBuffer[rxPos + 1].toInt() and 0xFF) shl 8) or
                (rxBuffer[rxPos + 2].toInt() and 0xFF)
            if (payloadLen > localSettings.maxFrameSize) {
                throw KNodeException(
                    "HTTP/2 frame payload size $payloadLen exceeds SETTINGS_MAX_FRAME_SIZE (${localSettings.maxFrameSize})",
                    code = "ERR_HTTP2_FRAME_SIZE_ERROR"
                )
            }
            if (availableRx() < 9 + payloadLen) {
                break
            }
            val typeCode = rxBuffer[rxPos + 3].toInt() and 0xFF
            val flags = rxBuffer[rxPos + 4].toInt() and 0xFF
            val streamId = ((rxBuffer[rxPos + 5].toInt() and 0x7F) shl 24) or
                ((rxBuffer[rxPos + 6].toInt() and 0xFF) shl 16) or
                ((rxBuffer[rxPos + 7].toInt() and 0xFF) shl 8) or
                (rxBuffer[rxPos + 8].toInt() and 0xFF)
            val payload = if (payloadLen == 0) {
                ByteArray(0)
            } else {
                rxBuffer.copyOfRange(rxPos + 9, rxPos + 9 + payloadLen)
            }
            rxPos += 9 + payloadLen
            frames.add(KNodeHttp2Frame(typeCode, flags, streamId, payload))
        }
        compactRx()
        return frames
    }

    fun feedEvents(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): List<KNodeHttp2Event> {
        val frames = feedFrames(chunk, offset, length)
        val events = ArrayList<KNodeHttp2Event>(frames.size)
        for (frame in frames) {
            processFrame(frame)?.let { events.add(it) }
        }
        return events
    }

    fun processFrame(frame: KNodeHttp2Frame): KNodeHttp2Event? {
        if (pendingHeaderBlockStreamId >= 0) {
            if (frame.type != KNodeHttp2FrameType.CONTINUATION || frame.streamId != pendingHeaderBlockStreamId) {
                throw KNodeException(
                    "Expected CONTINUATION frame for stream $pendingHeaderBlockStreamId, got ${frame.type} on stream ${frame.streamId}",
                    code = "ERR_HTTP2_PROTOCOL_ERROR"
                )
            }
            pendingHeaderFragment = pendingHeaderFragment + frame.payload
            if ((frame.flags and KNodeHttp2FrameFlags.END_HEADERS) != 0) {
                return finalizePendingHeaders()
            }
            return null
        }

        return when (frame.type) {
            KNodeHttp2FrameType.DATA -> decodeDataFrame(frame)
            KNodeHttp2FrameType.HEADERS -> decodeHeadersFrame(frame)
            KNodeHttp2FrameType.PRIORITY -> decodePriorityFrame(frame)
            KNodeHttp2FrameType.RST_STREAM -> decodeRstStreamFrame(frame)
            KNodeHttp2FrameType.SETTINGS -> decodeSettingsFrame(frame)
            KNodeHttp2FrameType.PUSH_PROMISE -> decodePushPromiseFrame(frame)
            KNodeHttp2FrameType.PING -> decodePingFrame(frame)
            KNodeHttp2FrameType.GOAWAY -> decodeGoAwayFrame(frame)
            KNodeHttp2FrameType.WINDOW_UPDATE -> decodeWindowUpdateFrame(frame)
            KNodeHttp2FrameType.CONTINUATION ->
                throw KNodeException("Unexpected CONTINUATION frame without active header block", code = "ERR_HTTP2_PROTOCOL_ERROR")
            KNodeHttp2FrameType.UNKNOWN -> null
        }
    }

    fun encodeSettings(settings: KNodeHttp2Settings): ByteArray {
        localSettings = settings
        hpackDecoder.updateAllowedTableSize(settings.headerTableSize)
        val pairs = ArrayList<Pair<Int, Long>>(6)
        pairs.add(KNodeHttp2Settings.ID_HEADER_TABLE_SIZE to settings.headerTableSize.toLong())
        pairs.add(KNodeHttp2Settings.ID_ENABLE_PUSH to if (settings.enablePush) 1L else 0L)
        if (settings.maxConcurrentStreams != 0xFFFF_FFFFL) {
            pairs.add(KNodeHttp2Settings.ID_MAX_CONCURRENT_STREAMS to settings.maxConcurrentStreams)
        }
        pairs.add(KNodeHttp2Settings.ID_INITIAL_WINDOW_SIZE to settings.initialWindowSize.toLong())
        pairs.add(KNodeHttp2Settings.ID_MAX_FRAME_SIZE to settings.maxFrameSize.toLong())
        if (settings.maxHeaderListSize != 0xFFFF_FFFFL) {
            pairs.add(KNodeHttp2Settings.ID_MAX_HEADER_LIST_SIZE to settings.maxHeaderListSize)
        }
        val payload = ByteArray(pairs.size * 6)
        for (i in pairs.indices) {
            val (id, value) = pairs[i]
            val base = i * 6
            payload[base] = ((id ushr 8) and 0xFF).toByte()
            payload[base + 1] = (id and 0xFF).toByte()
            writeUInt32BE(payload, base + 2, value)
        }
        return encodeFrame(KNodeHttp2FrameType.SETTINGS.code, KNodeHttp2FrameFlags.NONE, 0, payload)
    }

    fun encodeSettingsAck(): ByteArray =
        encodeFrame(KNodeHttp2FrameType.SETTINGS.code, KNodeHttp2FrameFlags.ACK, 0, ByteArray(0))

    fun encodeHeaders(
        streamId: Int,
        headers: List<KNodeHttp2Header>,
        endStream: Boolean = false,
        useHuffman: Boolean = true
    ): ByteArray {
        requireStreamIdPositive(streamId, "HEADERS")
        val block = hpackEncoder.encode(headers, useHuffman)
        val maxFrame = remoteSettings.maxFrameSize.coerceAtLeast(16384)
        if (block.size <= maxFrame) {
            val flags = KNodeHttp2FrameFlags.END_HEADERS or
                if (endStream) KNodeHttp2FrameFlags.END_STREAM else 0
            return encodeFrame(KNodeHttp2FrameType.HEADERS.code, flags, streamId, block)
        }

        val chunks = ArrayList<ByteArray>()
        var off = 0
        var first = true
        while (off < block.size) {
            val sliceLen = minOf(maxFrame, block.size - off)
            val isLast = off + sliceLen >= block.size
            val slice = block.copyOfRange(off, off + sliceLen)
            val frameType = if (first) KNodeHttp2FrameType.HEADERS.code else KNodeHttp2FrameType.CONTINUATION.code
            var flags = 0
            if (first && endStream) flags = flags or KNodeHttp2FrameFlags.END_STREAM
            if (isLast) flags = flags or KNodeHttp2FrameFlags.END_HEADERS
            chunks.add(encodeFrame(frameType, flags, streamId, slice))
            first = false
            off += sliceLen
        }
        return concatArrays(chunks)
    }

    fun encodeData(
        streamId: Int,
        data: ByteArray,
        endStream: Boolean = false,
        offset: Int = 0,
        length: Int = data.size - offset
    ): ByteArray {
        requireStreamIdPositive(streamId, "DATA")
        if (offset < 0 || length < 0 || offset + length > data.size) {
            throw KNodeException(
                "Invalid HTTP/2 DATA slice offset=$offset length=$length size=${data.size}",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        val maxFrame = remoteSettings.maxFrameSize.coerceAtLeast(16384)
        if (length == 0) {
            val flags = if (endStream) KNodeHttp2FrameFlags.END_STREAM else 0
            return encodeFrame(KNodeHttp2FrameType.DATA.code, flags, streamId, ByteArray(0))
        }
        val chunks = ArrayList<ByteArray>()
        var cur = offset
        val end = offset + length
        while (cur < end) {
            val sliceLen = minOf(maxFrame, end - cur)
            val isLast = cur + sliceLen >= end
            val flags = if (isLast && endStream) KNodeHttp2FrameFlags.END_STREAM else 0
            chunks.add(encodeFrame(KNodeHttp2FrameType.DATA.code, flags, streamId, data.copyOfRange(cur, cur + sliceLen)))
            cur += sliceLen
        }
        return concatArrays(chunks)
    }

    fun encodePing(opaqueData: ByteArray, ack: Boolean = false): ByteArray {
        if (opaqueData.size != 8) {
            throw KNodeException("HTTP/2 PING payload must be exactly 8 bytes, got ${opaqueData.size}", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        }
        return encodeFrame(
            KNodeHttp2FrameType.PING.code,
            if (ack) KNodeHttp2FrameFlags.ACK else KNodeHttp2FrameFlags.NONE,
            0,
            opaqueData
        )
    }

    fun encodeWindowUpdate(streamId: Int, increment: Int): ByteArray {
        if (increment <= 0) {
            throw KNodeException("HTTP/2 WINDOW_UPDATE increment must be > 0, got $increment", code = "ERR_HTTP2_PROTOCOL_ERROR")
        }
        val payload = ByteArray(4)
        writeUInt32BE(payload, 0, increment.toLong() and 0x7FFF_FFFFL)
        return encodeFrame(KNodeHttp2FrameType.WINDOW_UPDATE.code, KNodeHttp2FrameFlags.NONE, streamId, payload)
    }

    fun encodeRstStream(streamId: Int, errorCode: Long): ByteArray {
        requireStreamIdPositive(streamId, "RST_STREAM")
        val payload = ByteArray(4)
        writeUInt32BE(payload, 0, errorCode)
        return encodeFrame(KNodeHttp2FrameType.RST_STREAM.code, KNodeHttp2FrameFlags.NONE, streamId, payload)
    }

    fun encodeGoAway(lastStreamId: Int, errorCode: Long, debugData: ByteArray = ByteArray(0)): ByteArray {
        val payload = ByteArray(8 + debugData.size)
        writeUInt32BE(payload, 0, lastStreamId.toLong() and 0x7FFF_FFFFL)
        writeUInt32BE(payload, 4, errorCode)
        if (debugData.isNotEmpty()) {
            debugData.copyInto(payload, destinationOffset = 8)
        }
        return encodeFrame(KNodeHttp2FrameType.GOAWAY.code, KNodeHttp2FrameFlags.NONE, 0, payload)
    }

    private fun decodeDataFrame(frame: KNodeHttp2Frame): KNodeHttp2DataEvent {
        requireStreamIdPositive(frame.streamId, "DATA")
        val payload = unwrapPadding(frame.payload, (frame.flags and KNodeHttp2FrameFlags.PADDED) != 0, "DATA")
        val endStream = (frame.flags and KNodeHttp2FrameFlags.END_STREAM) != 0
        return KNodeHttp2DataEvent(frame.streamId, payload, endStream)
    }

    private fun decodeHeadersFrame(frame: KNodeHttp2Frame): KNodeHttp2HeadersEvent? {
        requireStreamIdPositive(frame.streamId, "HEADERS")
        val padded = (frame.flags and KNodeHttp2FrameFlags.PADDED) != 0
        val priority = (frame.flags and KNodeHttp2FrameFlags.PRIORITY) != 0
        val p = frame.payload
        var start = 0
        var end = p.size
        if (padded) {
            if (p.isEmpty()) throw KNodeException("Empty padded HEADERS frame", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
            val padLen = p[0].toInt() and 0xFF
            start = 1
            end -= padLen
            if (end < start) throw KNodeException("HTTP/2 HEADERS padding exceeds payload", code = "ERR_HTTP2_PROTOCOL_ERROR")
        }
        var exclusive = false
        var dep = 0
        var weight = 16
        if (priority) {
            if (end - start < 5) throw KNodeException("Truncated PRIORITY field in HEADERS frame", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
            val rawDep = readInt32BE(p, start)
            exclusive = (rawDep and Int.MIN_VALUE) != 0
            dep = rawDep and 0x7FFF_FFFF
            weight = (p[start + 4].toInt() and 0xFF) + 1
            start += 5
        }
        val fragment = p.copyOfRange(start, end)
        val endStream = (frame.flags and KNodeHttp2FrameFlags.END_STREAM) != 0
        val endHeaders = (frame.flags and KNodeHttp2FrameFlags.END_HEADERS) != 0
        if (!endHeaders) {
            pendingHeaderBlockStreamId = frame.streamId
            pendingHeaderIsPushPromise = false
            pendingEndStream = endStream
            pendingExclusive = exclusive
            pendingStreamDependency = dep
            pendingWeight = weight
            pendingHeaderFragment = fragment
            return null
        }
        val headers = hpackDecoder.decode(fragment)
        return KNodeHttp2HeadersEvent(frame.streamId, headers, endStream, exclusive, dep, weight)
    }

    private fun decodePushPromiseFrame(frame: KNodeHttp2Frame): KNodeHttp2PushPromiseEvent? {
        requireStreamIdPositive(frame.streamId, "PUSH_PROMISE")
        val padded = (frame.flags and KNodeHttp2FrameFlags.PADDED) != 0
        val p = frame.payload
        var start = 0
        var end = p.size
        if (padded) {
            if (p.isEmpty()) throw KNodeException("Empty padded PUSH_PROMISE frame", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
            val padLen = p[0].toInt() and 0xFF
            start = 1
            end -= padLen
        }
        if (end - start < 4) throw KNodeException("Truncated PUSH_PROMISE frame", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        val promisedId = readInt32BE(p, start) and 0x7FFF_FFFF
        start += 4
        val fragment = p.copyOfRange(start, end)
        if ((frame.flags and KNodeHttp2FrameFlags.END_HEADERS) == 0) {
            pendingHeaderBlockStreamId = frame.streamId
            pendingHeaderIsPushPromise = true
            pendingPromisedStreamId = promisedId
            pendingHeaderFragment = fragment
            return null
        }
        return KNodeHttp2PushPromiseEvent(frame.streamId, promisedId, hpackDecoder.decode(fragment))
    }

    private fun finalizePendingHeaders(): KNodeHttp2Event {
        val streamId = pendingHeaderBlockStreamId
        val isPush = pendingHeaderIsPushPromise
        val promisedId = pendingPromisedStreamId
        val endStream = pendingEndStream
        val exclusive = pendingExclusive
        val dep = pendingStreamDependency
        val weight = pendingWeight
        val fragment = pendingHeaderFragment
        clearPendingContinuation()

        val decoded = hpackDecoder.decode(fragment)
        return if (isPush) {
            KNodeHttp2PushPromiseEvent(streamId, promisedId, decoded)
        } else {
            KNodeHttp2HeadersEvent(streamId, decoded, endStream, exclusive, dep, weight)
        }
    }

    private fun decodePriorityFrame(frame: KNodeHttp2Frame): KNodeHttp2PriorityEvent {
        requireStreamIdPositive(frame.streamId, "PRIORITY")
        if (frame.payload.size != 5) {
            throw KNodeException("HTTP/2 PRIORITY frame must be 5 bytes, got ${frame.payload.size}", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        }
        val rawDep = readInt32BE(frame.payload, 0)
        return KNodeHttp2PriorityEvent(
            streamId = frame.streamId,
            exclusive = (rawDep and Int.MIN_VALUE) != 0,
            streamDependency = rawDep and 0x7FFF_FFFF,
            weight = (frame.payload[4].toInt() and 0xFF) + 1
        )
    }

    private fun decodeRstStreamFrame(frame: KNodeHttp2Frame): KNodeHttp2RstStreamEvent {
        requireStreamIdPositive(frame.streamId, "RST_STREAM")
        if (frame.payload.size != 4) {
            throw KNodeException("HTTP/2 RST_STREAM frame must be 4 bytes, got ${frame.payload.size}", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        }
        return KNodeHttp2RstStreamEvent(frame.streamId, readUInt32BE(frame.payload, 0))
    }

    private fun decodeSettingsFrame(frame: KNodeHttp2Frame): KNodeHttp2SettingsEvent {
        if (frame.streamId != 0) {
            throw KNodeException("HTTP/2 SETTINGS frame must use stream 0", code = "ERR_HTTP2_PROTOCOL_ERROR")
        }
        val ack = (frame.flags and KNodeHttp2FrameFlags.ACK) != 0
        if (ack) {
            if (frame.payload.isNotEmpty()) {
                throw KNodeException("HTTP/2 SETTINGS ACK frame must have empty payload", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
            }
            return KNodeHttp2SettingsEvent(ack = true, parameters = emptyMap())
        }
        if (frame.payload.size % 6 != 0) {
            throw KNodeException("HTTP/2 SETTINGS payload length must be multiple of 6", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        }
        val params = LinkedHashMap<Int, Long>()
        var idx = 0
        var updatedRemote = remoteSettings
        while (idx < frame.payload.size) {
            val id = ((frame.payload[idx].toInt() and 0xFF) shl 8) or (frame.payload[idx + 1].toInt() and 0xFF)
            val value = readUInt32BE(frame.payload, idx + 2)
            params[id] = value
            when (id) {
                KNodeHttp2Settings.ID_HEADER_TABLE_SIZE -> {
                    val sz = value.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    updatedRemote = updatedRemote.copy(headerTableSize = sz)
                    hpackEncoder.updateAllowedTableSize(sz)
                }
                KNodeHttp2Settings.ID_ENABLE_PUSH -> {
                    if (value != 0L && value != 1L) {
                        throw KNodeException("Invalid SETTINGS_ENABLE_PUSH value: $value", code = "ERR_HTTP2_PROTOCOL_ERROR")
                    }
                    updatedRemote = updatedRemote.copy(enablePush = value == 1L)
                }
                KNodeHttp2Settings.ID_MAX_CONCURRENT_STREAMS -> {
                    updatedRemote = updatedRemote.copy(maxConcurrentStreams = value)
                }
                KNodeHttp2Settings.ID_INITIAL_WINDOW_SIZE -> {
                    if (value > 0x7FFF_FFFFL) {
                        throw KNodeException("SETTINGS_INITIAL_WINDOW_SIZE overflow: $value", code = "ERR_HTTP2_FLOW_CONTROL_ERROR")
                    }
                    updatedRemote = updatedRemote.copy(initialWindowSize = value.toInt())
                }
                KNodeHttp2Settings.ID_MAX_FRAME_SIZE -> {
                    if (value < 16384L || value > 16_777_215L) {
                        throw KNodeException("Invalid SETTINGS_MAX_FRAME_SIZE: $value", code = "ERR_HTTP2_PROTOCOL_ERROR")
                    }
                    updatedRemote = updatedRemote.copy(maxFrameSize = value.toInt())
                }
                KNodeHttp2Settings.ID_MAX_HEADER_LIST_SIZE -> {
                    updatedRemote = updatedRemote.copy(maxHeaderListSize = value)
                }
            }
            idx += 6
        }
        remoteSettings = updatedRemote
        return KNodeHttp2SettingsEvent(ack = false, parameters = params)
    }

    private fun decodePingFrame(frame: KNodeHttp2Frame): KNodeHttp2PingEvent {
        if (frame.streamId != 0) {
            throw KNodeException("HTTP/2 PING frame must use stream 0", code = "ERR_HTTP2_PROTOCOL_ERROR")
        }
        if (frame.payload.size != 8) {
            throw KNodeException("HTTP/2 PING payload must be 8 bytes, got ${frame.payload.size}", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        }
        return KNodeHttp2PingEvent((frame.flags and KNodeHttp2FrameFlags.ACK) != 0, frame.payload)
    }

    private fun decodeGoAwayFrame(frame: KNodeHttp2Frame): KNodeHttp2GoAwayEvent {
        if (frame.streamId != 0) {
            throw KNodeException("HTTP/2 GOAWAY frame must use stream 0", code = "ERR_HTTP2_PROTOCOL_ERROR")
        }
        if (frame.payload.size < 8) {
            throw KNodeException("HTTP/2 GOAWAY payload must be at least 8 bytes", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        }
        val lastStreamId = readInt32BE(frame.payload, 0) and 0x7FFF_FFFF
        val errorCode = readUInt32BE(frame.payload, 4)
        val debugData = if (frame.payload.size > 8) {
            frame.payload.copyOfRange(8, frame.payload.size)
        } else {
            ByteArray(0)
        }
        return KNodeHttp2GoAwayEvent(lastStreamId, errorCode, debugData)
    }

    private fun decodeWindowUpdateFrame(frame: KNodeHttp2Frame): KNodeHttp2WindowUpdateEvent {
        if (frame.payload.size != 4) {
            throw KNodeException("HTTP/2 WINDOW_UPDATE frame must be 4 bytes", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        }
        val inc = readInt32BE(frame.payload, 0) and 0x7FFF_FFFF
        if (inc == 0) {
            throw KNodeException("HTTP/2 WINDOW_UPDATE increment must not be 0", code = "ERR_HTTP2_PROTOCOL_ERROR")
        }
        return KNodeHttp2WindowUpdateEvent(frame.streamId, inc)
    }

    private fun unwrapPadding(payload: ByteArray, padded: Boolean, frameName: String): ByteArray {
        if (!padded) return payload
        if (payload.isEmpty()) {
            throw KNodeException("Empty padded HTTP/2 $frameName frame", code = "ERR_HTTP2_FRAME_SIZE_ERROR")
        }
        val padLen = payload[0].toInt() and 0xFF
        val dataEnd = payload.size - padLen
        if (dataEnd < 1) {
            throw KNodeException("HTTP/2 $frameName pad length $padLen exceeds payload ${payload.size}", code = "ERR_HTTP2_PROTOCOL_ERROR")
        }
        return payload.copyOfRange(1, dataEnd)
    }

    private fun clearPendingContinuation() {
        pendingHeaderBlockStreamId = -1
        pendingHeaderIsPushPromise = false
        pendingPromisedStreamId = 0
        pendingEndStream = false
        pendingExclusive = false
        pendingStreamDependency = 0
        pendingWeight = 16
        pendingHeaderFragment = ByteArray(0)
    }

    private fun availableRx(): Int = rxBuffer.size - rxPos

    private fun appendRx(chunk: ByteArray, offset: Int, length: Int) {
        val rem = availableRx()
        val next = ByteArray(rem + length)
        if (rem > 0) {
            rxBuffer.copyInto(next, destinationOffset = 0, startIndex = rxPos, endIndex = rxBuffer.size)
        }
        chunk.copyInto(next, destinationOffset = rem, startIndex = offset, endIndex = offset + length)
        rxBuffer = next
        rxPos = 0
    }

    private fun compactRx() {
        if (rxPos == 0) return
        if (rxPos >= rxBuffer.size) {
            rxBuffer = ByteArray(0)
            rxPos = 0
        } else if (rxPos > 4096) {
            rxBuffer = rxBuffer.copyOfRange(rxPos, rxBuffer.size)
            rxPos = 0
        }
    }

    private fun requireStreamIdPositive(streamId: Int, frameName: String) {
        if (streamId <= 0) {
            throw KNodeException("HTTP/2 $frameName frame requires positive stream ID, got $streamId", code = "ERR_HTTP2_PROTOCOL_ERROR")
        }
    }

    private fun concatArrays(parts: List<ByteArray>): ByteArray {
        val total = parts.sumOf { it.size }
        val out = ByteArray(total)
        var off = 0
        for (part in parts) {
            part.copyInto(out, destinationOffset = off)
            off += part.size
        }
        return out
    }

    companion object {
        const val CLIENT_PREFACE: String = "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"
        val CLIENT_PREFACE_BYTES: ByteArray = CLIENT_PREFACE.encodeToByteArray()

        fun encodeFrame(typeCode: Int, flags: Int, streamId: Int, payload: ByteArray): ByteArray {
            val len = payload.size
            val out = ByteArray(9 + len)
            out[0] = ((len ushr 16) and 0xFF).toByte()
            out[1] = ((len ushr 8) and 0xFF).toByte()
            out[2] = (len and 0xFF).toByte()
            out[3] = (typeCode and 0xFF).toByte()
            out[4] = (flags and 0xFF).toByte()
            writeUInt32BE(out, 5, streamId.toLong() and 0x7FFF_FFFFL)
            if (len > 0) {
                payload.copyInto(out, destinationOffset = 9)
            }
            return out
        }

        private fun readInt32BE(data: ByteArray, offset: Int): Int =
            ((data[offset].toInt() and 0xFF) shl 24) or
                ((data[offset + 1].toInt() and 0xFF) shl 16) or
                ((data[offset + 2].toInt() and 0xFF) shl 8) or
                (data[offset + 3].toInt() and 0xFF)

        private fun readUInt32BE(data: ByteArray, offset: Int): Long =
            readInt32BE(data, offset).toLong() and 0xFFFF_FFFFL

        private fun writeUInt32BE(data: ByteArray, offset: Int, value: Long) {
            data[offset] = ((value ushr 24) and 0xFFL).toByte()
            data[offset + 1] = ((value ushr 16) and 0xFFL).toByte()
            data[offset + 2] = ((value ushr 8) and 0xFFL).toByte()
            data[offset + 3] = (value and 0xFFL).toByte()
        }
    }
}
