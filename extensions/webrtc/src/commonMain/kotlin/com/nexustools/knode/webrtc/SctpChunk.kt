package com.nexustools.knode.webrtc

/**
 * Raw RFC 4960 SCTP chunk with type, flags, and unpadded value payload.
 */
data class SctpChunk(
    val type: Int,
    val flags: Int = 0,
    val value: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SctpChunk) return false
        return type == other.type && flags == other.flags && value.contentEquals(other.value)
    }

    override fun hashCode(): Int {
        var result = type
        result = 31 * result + flags
        result = 31 * result + value.contentHashCode()
        return result
    }
}
