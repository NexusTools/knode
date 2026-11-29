package com.nexustools.knode.websockets.common

/**
 * Reassembles fragmented RFC 6455 data messages with interleaved control frames,
 * applies RFC 7692 `permessage-deflate` decompression when RSV1 is active,
 * enforces strict UTF-8 validity, and validates CLOSE payload codes/reasons.
 */
class WsMessageAssembler(
    private val maxMessageBytes: Long = WsFrameParser.DEFAULT_MAX_PAYLOAD_BYTES,
    private val deflate: WsPerMessageDeflate? = null,
    private val validateUtf8: Boolean = true
) {
    private var fragmentOpcode: WsOpcode? = null
    private var fragmentCompressed = false
    private val fragments = ArrayList<ByteArray>()
    private var accumulatedSize = 0L

    fun reset() {
        fragmentOpcode = null
        fragmentCompressed = false
        fragments.clear()
        accumulatedSize = 0L
    }

    fun feed(frames: List<WsFrame>): List<WsDecodedEvent> {
        if (frames.isEmpty()) return emptyList()
        val events = ArrayList<WsDecodedEvent>(frames.size)
        for (frame in frames) {
            processFrame(frame)?.let { events.add(it) }
        }
        return events
    }

    fun processFrame(frame: WsFrame): WsDecodedEvent? {
        if (frame.opcode.isControl) {
            return handleControlFrame(frame)
        }

        if (frame.opcode == WsOpcode.CONTINUATION) {
            val activeOpcode = fragmentOpcode
                ?: throw WsException(
                    message = "Unexpected WebSocket CONTINUATION frame with no active fragmented message",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_UNEXPECTED_CONTINUATION"
                )
            if (frame.rsv1) {
                throw WsException(
                    message = "RSV1 bit must not be set on CONTINUATION frame",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_RSV1_ON_CONTINUATION"
                )
            }
            appendFragment(frame.payload)
            if (!frame.fin) {
                return null
            }
            val combined = mergeFragments()
            val wasCompressed = fragmentCompressed
            reset()
            return finalizeDataMessage(activeOpcode, combined, wasCompressed)
        }

        if (fragmentOpcode != null) {
            throw WsException(
                message = "New data frame (${frame.opcode}) received before previous fragmented message completed",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INTERLEAVED_DATA_FRAME"
            )
        }

        if (frame.rsv1 && deflate == null) {
            throw WsException(
                message = "Compressed frame (RSV1=1) received without negotiated permessage-deflate",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_UNEXPECTED_RSV1"
            )
        }

        if (frame.fin) {
            checkSizeLimit(frame.payload.size.toLong())
            return finalizeDataMessage(frame.opcode, frame.payload, frame.rsv1)
        }

        fragmentOpcode = frame.opcode
        fragmentCompressed = frame.rsv1
        appendFragment(frame.payload)
        return null
    }

    private fun handleControlFrame(frame: WsFrame): WsDecodedEvent {
        return when (frame.opcode) {
            WsOpcode.PING -> WsDecodedEvent.Ping(frame.payload)
            WsOpcode.PONG -> WsDecodedEvent.Pong(frame.payload)
            WsOpcode.CLOSE -> parseCloseFrame(frame.payload)
            else -> throw WsException(
                message = "Unexpected control opcode: ${frame.opcode}",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_UNKNOWN_OPCODE"
            )
        }
    }

    private fun parseCloseFrame(payload: ByteArray): WsDecodedEvent.Close {
        if (payload.isEmpty()) {
            return WsDecodedEvent.Close(WsCloseCode.NO_STATUS_RECEIVED.code, "")
        }
        if (payload.size == 1) {
            throw WsException(
                message = "Invalid 1-byte WebSocket CLOSE payload",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_CLOSE_PAYLOAD"
            )
        }
        val code = ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
        if (!WsCloseCode.isValidWireCode(code)) {
            throw WsException(
                message = "Invalid WebSocket close code on wire: $code",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_CLOSE_CODE"
            )
        }
        val reason = if (payload.size > 2) {
            if (validateUtf8) {
                WsUtf8Validator.decodeStrict(payload, 2, payload.size - 2)
            } else {
                payload.decodeToString(2, payload.size)
            }
        } else {
            ""
        }
        return WsDecodedEvent.Close(code, reason)
    }

    private fun finalizeDataMessage(
        opcode: WsOpcode,
        rawPayload: ByteArray,
        compressed: Boolean
    ): WsDecodedEvent {
        val bytes = if (compressed) {
            val codec = deflate ?: throw WsException(
                message = "permessage-deflate codec is not active",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_DEFLATE_UNCONFIGURED"
            )
            codec.decompress(rawPayload)
        } else {
            rawPayload
        }
        checkSizeLimit(bytes.size.toLong())
        return when (opcode) {
            WsOpcode.TEXT -> {
                val text = if (validateUtf8) {
                    WsUtf8Validator.decodeStrict(bytes)
                } else {
                    bytes.decodeToString()
                }
                WsDecodedEvent.Text(text)
            }
            WsOpcode.BINARY -> WsDecodedEvent.Binary(bytes)
            else -> throw WsException(
                message = "Unsupported data opcode: $opcode",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_OPCODE"
            )
        }
    }

    private fun appendFragment(payload: ByteArray) {
        accumulatedSize += payload.size.toLong()
        checkSizeLimit(accumulatedSize)
        if (payload.isNotEmpty()) {
            fragments.add(payload)
        }
    }

    private fun mergeFragments(): ByteArray {
        if (fragments.isEmpty()) return ByteArray(0)
        if (fragments.size == 1) return fragments[0]
        val total = fragments.sumOf { it.size }
        val out = ByteArray(total)
        var pos = 0
        for (part in fragments) {
            part.copyInto(out, destinationOffset = pos)
            pos += part.size
        }
        return out
    }

    private fun checkSizeLimit(size: Long) {
        if (maxMessageBytes > 0L && size > maxMessageBytes) {
            throw WsException(
                message = "WebSocket message size ($size bytes) exceeds maxMessageBytes ($maxMessageBytes)",
                closeCode = WsCloseCode.MESSAGE_TOO_BIG.code,
                code = "ERR_WS_MESSAGE_TOO_BIG"
            )
        }
    }
}
