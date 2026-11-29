package com.nexustools.knode.websockets.common

/**
 * RFC 6455 section 5.2 wire frame encoder supporting 7/16/64-bit payload lengths,
 * client XOR masking, control frame validation, and automatic fragmentation.
 */
object WsFrameEncoder {
    fun encode(frame: WsFrame): ByteArray {
        if (frame.opcode.isControl) {
            if (!frame.fin) {
                throw WsException(
                    message = "RFC 6455 control frames must not be fragmented (FIN must be 1)",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_FRAGMENTED_CONTROL"
                )
            }
            if (frame.payload.size > 125) {
                throw WsException(
                    message = "RFC 6455 control frame payload exceeds 125 bytes (${frame.payload.size})",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_CONTROL_PAYLOAD_TOO_LARGE"
                )
            }
            if (frame.rsv1 || frame.rsv2 || frame.rsv3) {
                throw WsException(
                    message = "RFC 6455 control frames must have RSV1/2/3 bits clear",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_RESERVED_BITS"
                )
            }
        }

        val payloadLen = frame.payload.size
        val lenHeaderSize = when {
            payloadLen <= 125 -> 0
            payloadLen <= 65535 -> 2
            else -> 8
        }
        val maskKey = if (frame.masked) (frame.maskingKey ?: WsMaskingKey.generate()) else null
        val maskHeaderSize = if (maskKey != null) 4 else 0
        val headerSize = 2 + lenHeaderSize + maskHeaderSize

        val out = ByteArray(headerSize + payloadLen)
        var b0 = frame.opcode.code and 0x0F
        if (frame.fin) b0 = b0 or 0x80
        if (frame.rsv1) b0 = b0 or 0x40
        if (frame.rsv2) b0 = b0 or 0x20
        if (frame.rsv3) b0 = b0 or 0x10
        out[0] = b0.toByte()

        val maskBit = if (maskKey != null) 0x80 else 0
        var cursor = 2
        when {
            payloadLen <= 125 -> {
                out[1] = (maskBit or payloadLen).toByte()
            }
            payloadLen <= 65535 -> {
                out[1] = (maskBit or 126).toByte()
                out[2] = ((payloadLen ushr 8) and 0xFF).toByte()
                out[3] = (payloadLen and 0xFF).toByte()
                cursor = 4
            }
            else -> {
                out[1] = (maskBit or 127).toByte()
                val longLen = payloadLen.toLong()
                for (shift in 56 downTo 0 step 8) {
                    out[cursor++] = ((longLen ushr shift) and 0xFFL).toByte()
                }
            }
        }

        if (maskKey != null) {
            maskKey.bytes.copyInto(out, destinationOffset = cursor)
            cursor += 4
        }

        if (payloadLen > 0) {
            frame.payload.copyInto(out, destinationOffset = cursor)
            maskKey?.applyInPlace(out, offset = cursor, length = payloadLen)
        }
        return out
    }

    fun encodeText(
        text: String,
        masked: Boolean,
        fin: Boolean = true,
        rsv1: Boolean = false,
        maskingKey: WsMaskingKey? = null
    ): ByteArray = encode(
        WsFrame(
            fin = fin,
            rsv1 = rsv1,
            opcode = WsOpcode.TEXT,
            masked = masked,
            maskingKey = maskingKey,
            payload = text.encodeToByteArray()
        )
    )

    fun encodeBinary(
        data: ByteArray,
        masked: Boolean,
        fin: Boolean = true,
        rsv1: Boolean = false,
        maskingKey: WsMaskingKey? = null
    ): ByteArray = encode(
        WsFrame(
            fin = fin,
            rsv1 = rsv1,
            opcode = WsOpcode.BINARY,
            masked = masked,
            maskingKey = maskingKey,
            payload = data
        )
    )

    fun encodePing(
        payload: ByteArray = ByteArray(0),
        masked: Boolean,
        maskingKey: WsMaskingKey? = null
    ): ByteArray = encode(
        WsFrame(
            fin = true,
            opcode = WsOpcode.PING,
            masked = masked,
            maskingKey = maskingKey,
            payload = payload
        )
    )

    fun encodePong(
        payload: ByteArray = ByteArray(0),
        masked: Boolean,
        maskingKey: WsMaskingKey? = null
    ): ByteArray = encode(
        WsFrame(
            fin = true,
            opcode = WsOpcode.PONG,
            masked = masked,
            maskingKey = maskingKey,
            payload = payload
        )
    )

    fun encodeClose(
        code: Int? = WsCloseCode.NORMAL_CLOSURE.code,
        reason: String = "",
        masked: Boolean,
        maskingKey: WsMaskingKey? = null
    ): ByteArray {
        val payload = if (code == null) {
            if (reason.isNotEmpty()) {
                throw WsException(
                    message = "Close reason cannot be provided without a close status code",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_INVALID_CLOSE_ARGS"
                )
            }
            ByteArray(0)
        } else {
            if (!WsCloseCode.isValidSendCode(code)) {
                throw WsException(
                    message = "Invalid WebSocket wire close status code: $code",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_INVALID_CLOSE_CODE"
                )
            }
            val reasonBytes = reason.encodeToByteArray()
            if (reasonBytes.size > 123) {
                throw WsException(
                    message = "Close reason exceeds 123 UTF-8 bytes (${reasonBytes.size})",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_CLOSE_REASON_TOO_LONG"
                )
            }
            ByteArray(2 + reasonBytes.size).also { out ->
                out[0] = ((code ushr 8) and 0xFF).toByte()
                out[1] = (code and 0xFF).toByte()
                reasonBytes.copyInto(out, destinationOffset = 2)
            }
        }
        return encode(
            WsFrame(
                fin = true,
                opcode = WsOpcode.CLOSE,
                masked = masked,
                maskingKey = maskingKey,
                payload = payload
            )
        )
    }

    fun encodeFragmented(
        opcode: WsOpcode,
        payload: ByteArray,
        maxFragmentSize: Int,
        masked: Boolean,
        rsv1OnFirst: Boolean = false
    ): List<ByteArray> {
        if (!opcode.isData || opcode == WsOpcode.CONTINUATION) {
            throw WsException(
                message = "Only TEXT or BINARY opcodes can be fragmented, got $opcode",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_FRAGMENT_OPCODE"
            )
        }
        if (maxFragmentSize <= 0 || payload.size <= maxFragmentSize) {
            return listOf(
                encode(
                    WsFrame(
                        fin = true,
                        rsv1 = rsv1OnFirst,
                        opcode = opcode,
                        masked = masked,
                        payload = payload
                    )
                )
            )
        }
        val chunks = ArrayList<ByteArray>((payload.size + maxFragmentSize - 1) / maxFragmentSize)
        var offset = 0
        var first = true
        while (offset < payload.size) {
            val end = minOf(offset + maxFragmentSize, payload.size)
            val isLast = end >= payload.size
            val slice = payload.copyOfRange(offset, end)
            chunks.add(
                encode(
                    WsFrame(
                        fin = isLast,
                        rsv1 = first && rsv1OnFirst,
                        opcode = if (first) opcode else WsOpcode.CONTINUATION,
                        masked = masked,
                        payload = slice
                    )
                )
            )
            first = false
            offset = end
        }
        return chunks
    }
}
