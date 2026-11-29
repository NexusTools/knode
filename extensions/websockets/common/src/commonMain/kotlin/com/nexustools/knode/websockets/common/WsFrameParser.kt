package com.nexustools.knode.websockets.common

/**
 * Incremental streaming RFC 6455 WebSocket frame parser handling split TCP reads,
 * masking validation, reserved-bit verification, control-frame rules, and payload size guards.
 */
class WsFrameParser(
    private val expectMasked: Boolean? = null,
    private val maxPayloadBytes: Long = DEFAULT_MAX_PAYLOAD_BYTES,
    private val allowRsv1: Boolean = false
) {
    private enum class State {
        HEADER_BASE,
        EXTENDED_LEN_16,
        EXTENDED_LEN_64,
        MASK_KEY,
        PAYLOAD
    }

    private var state = State.HEADER_BASE
    private var buffer = ByteArray(4096)
    private var readPos = 0
    private var writePos = 0

    private var currentFin = false
    private var currentRsv1 = false
    private var currentRsv2 = false
    private var currentRsv3 = false
    private var currentOpcode = WsOpcode.TEXT
    private var currentMasked = false
    private var currentLenCode = 0
    private var currentPayloadLen = 0L
    private var currentMaskKey: WsMaskingKey? = null

    fun reset() {
        state = State.HEADER_BASE
        readPos = 0
        writePos = 0
        currentMaskKey = null
        currentPayloadLen = 0L
    }

    fun feed(chunk: ByteArray, offset: Int = 0, length: Int = chunk.size - offset): List<WsFrame> {
        if (offset < 0 || length < 0 || offset + length > chunk.size) {
            throw WsException(
                message = "Invalid WebSocket feed slice offset=$offset length=$length size=${chunk.size}",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        if (length > 0) {
            appendBytes(chunk, offset, length)
        }

        val frames = ArrayList<WsFrame>()
        while (true) {
            val progressed = when (state) {
                State.HEADER_BASE -> parseHeaderBase()
                State.EXTENDED_LEN_16 -> parseExtendedLen16()
                State.EXTENDED_LEN_64 -> parseExtendedLen64()
                State.MASK_KEY -> parseMaskKey()
                State.PAYLOAD -> parsePayload(frames)
            }
            if (!progressed) break
        }
        compactIfNeeded()
        return frames
    }

    private fun parseHeaderBase(): Boolean {
        if (available() < 2) return false
        val b0 = buffer[readPos++].toInt() and 0xFF
        val b1 = buffer[readPos++].toInt() and 0xFF

        currentFin = (b0 and 0x80) != 0
        currentRsv1 = (b0 and 0x40) != 0
        currentRsv2 = (b0 and 0x20) != 0
        currentRsv3 = (b0 and 0x10) != 0
        val opcodeInt = b0 and 0x0F

        if (currentRsv2 || currentRsv3 || (currentRsv1 && !allowRsv1)) {
            throw WsException(
                message = "Non-zero reserved bits in WebSocket frame header (rsv1=$currentRsv1, rsv2=$currentRsv2, rsv3=$currentRsv3)",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_RESERVED_BITS"
            )
        }

        val opcode = WsOpcode.fromCode(opcodeInt)
            ?: throw WsException(
                message = "Unknown WebSocket opcode: 0x${opcodeInt.toString(16)}",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_UNKNOWN_OPCODE"
            )
        currentOpcode = opcode

        if (opcode.isControl) {
            if (!currentFin) {
                throw WsException(
                    message = "Control frame $opcode must not be fragmented",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_FRAGMENTED_CONTROL"
                )
            }
            if (currentRsv1) {
                throw WsException(
                    message = "Control frame $opcode must not set RSV1",
                    closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                    code = "ERR_WS_RESERVED_BITS"
                )
            }
        }

        currentMasked = (b1 and 0x80) != 0
        if (expectMasked != null && currentMasked != expectMasked) {
            throw WsException(
                message = if (expectMasked) {
                    "Client WebSocket frame must be masked"
                } else {
                    "Server WebSocket frame must not be masked"
                },
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_MASK_VIOLATION"
            )
        }

        currentLenCode = b1 and 0x7F
        if (opcode.isControl && currentLenCode > 125) {
            throw WsException(
                message = "Control frame $opcode payload length must be <= 125",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_CONTROL_PAYLOAD_TOO_LARGE"
            )
        }

        state = when (currentLenCode) {
            126 -> State.EXTENDED_LEN_16
            127 -> State.EXTENDED_LEN_64
            else -> {
                currentPayloadLen = currentLenCode.toLong()
                checkMaxPayload(currentPayloadLen)
                if (currentMasked) State.MASK_KEY else State.PAYLOAD
            }
        }
        return true
    }

    private fun parseExtendedLen16(): Boolean {
        if (available() < 2) return false
        val b0 = buffer[readPos++].toInt() and 0xFF
        val b1 = buffer[readPos++].toInt() and 0xFF
        val len = ((b0 shl 8) or b1).toLong()
        if (len < 126L) {
            throw WsException(
                message = "Non-minimal 16-bit payload length encoding ($len < 126)",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_NON_MINIMAL_LENGTH"
            )
        }
        currentPayloadLen = len
        checkMaxPayload(currentPayloadLen)
        state = if (currentMasked) State.MASK_KEY else State.PAYLOAD
        return true
    }

    private fun parseExtendedLen64(): Boolean {
        if (available() < 8) return false
        val first = buffer[readPos].toInt() and 0xFF
        if ((first and 0x80) != 0) {
            throw WsException(
                message = "64-bit WebSocket payload length MSB must be 0",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_64BIT_LENGTH"
            )
        }
        var len = 0L
        for (i in 0 until 8) {
            len = (len shl 8) or (buffer[readPos++].toLong() and 0xFFL)
        }
        if (len <= 65535L) {
            throw WsException(
                message = "Non-minimal 64-bit payload length encoding ($len <= 65535)",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_NON_MINIMAL_LENGTH"
            )
        }
        currentPayloadLen = len
        checkMaxPayload(currentPayloadLen)
        state = if (currentMasked) State.MASK_KEY else State.PAYLOAD
        return true
    }

    private fun parseMaskKey(): Boolean {
        if (available() < 4) return false
        val keyBytes = buffer.copyOfRange(readPos, readPos + 4)
        readPos += 4
        currentMaskKey = WsMaskingKey(keyBytes)
        state = State.PAYLOAD
        return true
    }

    private fun parsePayload(out: MutableList<WsFrame>): Boolean {
        val lenInt = currentPayloadLen.toInt()
        if (available() < lenInt) return false

        val payload = if (lenInt == 0) {
            ByteArray(0)
        } else {
            val copy = buffer.copyOfRange(readPos, readPos + lenInt)
            readPos += lenInt
            currentMaskKey?.applyInPlace(copy, 0, copy.size)
            copy
        }

        out.add(
            WsFrame(
                fin = currentFin,
                rsv1 = currentRsv1,
                rsv2 = currentRsv2,
                rsv3 = currentRsv3,
                opcode = currentOpcode,
                masked = currentMasked,
                maskingKey = currentMaskKey,
                payload = payload
            )
        )
        currentMaskKey = null
        currentPayloadLen = 0L
        state = State.HEADER_BASE
        return true
    }

    private fun checkMaxPayload(len: Long) {
        if (len > Int.MAX_VALUE.toLong() || (maxPayloadBytes > 0L && len > maxPayloadBytes)) {
            throw WsException(
                message = "WebSocket frame payload ($len bytes) exceeds maxPayloadBytes ($maxPayloadBytes)",
                closeCode = WsCloseCode.MESSAGE_TOO_BIG.code,
                code = "ERR_WS_PAYLOAD_TOO_BIG"
            )
        }
    }

    private fun available(): Int = writePos - readPos

    private fun appendBytes(chunk: ByteArray, offset: Int, length: Int) {
        val needed = available() + length
        if (needed > buffer.size) {
            var newCap = maxOf(buffer.size, 4096)
            while (newCap < needed) {
                newCap *= 2
            }
            val next = ByteArray(newCap)
            val avail = available()
            if (avail > 0) {
                buffer.copyInto(next, destinationOffset = 0, startIndex = readPos, endIndex = writePos)
            }
            buffer = next
            readPos = 0
            writePos = avail
        } else if (writePos + length > buffer.size) {
            val avail = available()
            if (avail > 0) {
                buffer.copyInto(buffer, destinationOffset = 0, startIndex = readPos, endIndex = writePos)
            }
            readPos = 0
            writePos = avail
        }
        chunk.copyInto(buffer, destinationOffset = writePos, startIndex = offset, endIndex = offset + length)
        writePos += length
    }

    private fun compactIfNeeded() {
        if (readPos == writePos) {
            readPos = 0
            writePos = 0
        } else if (readPos > 4096) {
            val avail = available()
            buffer.copyInto(buffer, destinationOffset = 0, startIndex = readPos, endIndex = writePos)
            readPos = 0
            writePos = avail
        }
    }

    companion object {
        const val DEFAULT_MAX_PAYLOAD_BYTES: Long = 16L * 1024L * 1024L
    }
}
