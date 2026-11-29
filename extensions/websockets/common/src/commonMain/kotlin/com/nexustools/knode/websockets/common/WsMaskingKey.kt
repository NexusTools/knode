package com.nexustools.knode.websockets.common

/**
 * RFC 6455 section 5.3 32-bit frame masking key with fast byte-array XOR masking/unmasking.
 */
class WsMaskingKey(rawBytes: ByteArray) {
    private val keyBytes: ByteArray = rawBytes.copyOf()

    init {
        if (rawBytes.size != 4) {
            throw WsException(
                message = "WebSocket masking key must be exactly 4 bytes, got ${rawBytes.size}",
                closeCode = WsCloseCode.PROTOCOL_ERROR.code,
                code = "ERR_WS_INVALID_MASK_KEY"
            )
        }
    }

    val bytes: ByteArray
        get() = keyBytes.copyOf()

    fun applyInPlace(data: ByteArray, offset: Int = 0, length: Int = data.size - offset) {
        if (offset < 0 || length < 0 || offset + length > data.size) {
            throw WsException(
                message = "Invalid masking slice offset=$offset length=$length size=${data.size}",
                code = "ERR_OUT_OF_RANGE"
            )
        }
        val k0 = keyBytes[0].toInt() and 0xFF
        val k1 = keyBytes[1].toInt() and 0xFF
        val k2 = keyBytes[2].toInt() and 0xFF
        val k3 = keyBytes[3].toInt() and 0xFF
        var i = 0
        while (i + 4 <= length) {
            val base = offset + i
            data[base] = ((data[base].toInt() and 0xFF) xor k0).toByte()
            data[base + 1] = ((data[base + 1].toInt() and 0xFF) xor k1).toByte()
            data[base + 2] = ((data[base + 2].toInt() and 0xFF) xor k2).toByte()
            data[base + 3] = ((data[base + 3].toInt() and 0xFF) xor k3).toByte()
            i += 4
        }
        while (i < length) {
            val pos = offset + i
            val keyByte = when (i and 3) {
                0 -> k0
                1 -> k1
                2 -> k2
                else -> k3
            }
            data[pos] = ((data[pos].toInt() and 0xFF) xor keyByte).toByte()
            i++
        }
    }

    fun applyCopy(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): ByteArray {
        val copy = data.copyOfRange(offset, offset + length)
        applyInPlace(copy, 0, copy.size)
        return copy
    }

    override fun equals(other: Any?): Boolean =
        other is WsMaskingKey && keyBytes.contentEquals(other.keyBytes)

    override fun hashCode(): Int = keyBytes.contentHashCode()

    override fun toString(): String =
        "WsMaskingKey(${keyBytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }})"

    companion object {
        fun generate(): WsMaskingKey = WsMaskingKey(WsCryptoHelper.randomBytes(4).toByteArray())
    }
}
