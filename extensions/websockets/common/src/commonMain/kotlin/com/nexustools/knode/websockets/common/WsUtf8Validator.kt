package com.nexustools.knode.websockets.common

/**
 * Strict RFC 3629 UTF-8 validator rejecting overlong encodings, UTF-16 surrogates,
 * out-of-range code points (> U+10FFFF), and truncated or invalid continuation bytes.
 */
object WsUtf8Validator {
    fun isValid(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): Boolean {
        if (offset < 0 || length < 0 || offset + length > bytes.size) return false
        var i = offset
        val end = offset + length
        while (i < end) {
            val b0 = bytes[i].toInt() and 0xFF
            when {
                b0 <= 0x7F -> i++
                b0 in 0xC2..0xDF -> {
                    if (i + 1 >= end) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    if ((b1 and 0xC0) != 0x80) return false
                    i += 2
                }
                b0 == 0xE0 -> {
                    if (i + 2 >= end) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    val b2 = bytes[i + 2].toInt() and 0xFF
                    if (b1 !in 0xA0..0xBF || (b2 and 0xC0) != 0x80) return false
                    i += 3
                }
                b0 in 0xE1..0xEC || b0 in 0xEE..0xEF -> {
                    if (i + 2 >= end) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    val b2 = bytes[i + 2].toInt() and 0xFF
                    if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80) return false
                    i += 3
                }
                b0 == 0xED -> {
                    // Reject UTF-16 surrogates U+D800..U+DFFF (second byte >= 0xA0)
                    if (i + 2 >= end) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    val b2 = bytes[i + 2].toInt() and 0xFF
                    if (b1 !in 0x80..0x9F || (b2 and 0xC0) != 0x80) return false
                    i += 3
                }
                b0 == 0xF0 -> {
                    if (i + 3 >= end) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    val b2 = bytes[i + 2].toInt() and 0xFF
                    val b3 = bytes[i + 3].toInt() and 0xFF
                    if (b1 !in 0x90..0xBF || (b2 and 0xC0) != 0x80 || (b3 and 0xC0) != 0x80) return false
                    i += 4
                }
                b0 in 0xF1..0xF3 -> {
                    if (i + 3 >= end) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    val b2 = bytes[i + 2].toInt() and 0xFF
                    val b3 = bytes[i + 3].toInt() and 0xFF
                    if ((b1 and 0xC0) != 0x80 || (b2 and 0xC0) != 0x80 || (b3 and 0xC0) != 0x80) return false
                    i += 4
                }
                b0 == 0xF4 -> {
                    if (i + 3 >= end) return false
                    val b1 = bytes[i + 1].toInt() and 0xFF
                    val b2 = bytes[i + 2].toInt() and 0xFF
                    val b3 = bytes[i + 3].toInt() and 0xFF
                    if (b1 !in 0x80..0x8F || (b2 and 0xC0) != 0x80 || (b3 and 0xC0) != 0x80) return false
                    i += 4
                }
                else -> return false
            }
        }
        return true
    }

    fun decodeStrict(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset): String {
        if (!isValid(bytes, offset, length)) {
            throw WsException(
                message = "Invalid UTF-8 payload in WebSocket frame",
                closeCode = WsCloseCode.INVALID_FRAME_PAYLOAD_DATA.code,
                code = "ERR_WS_INVALID_UTF8"
            )
        }
        return bytes.decodeToString(startIndex = offset, endIndex = offset + length)
    }
}
