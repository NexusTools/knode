package com.nexustools.knode.websockets.common

/**
 * Immutable representation of an RFC 6455 WebSocket wire frame.
 */
data class WsFrame(
    val fin: Boolean = true,
    val rsv1: Boolean = false,
    val rsv2: Boolean = false,
    val rsv3: Boolean = false,
    val opcode: WsOpcode,
    val masked: Boolean = false,
    val maskingKey: WsMaskingKey? = null,
    val payload: ByteArray = ByteArray(0)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is WsFrame) return false
        return fin == other.fin &&
            rsv1 == other.rsv1 &&
            rsv2 == other.rsv2 &&
            rsv3 == other.rsv3 &&
            opcode == other.opcode &&
            masked == other.masked &&
            maskingKey == other.maskingKey &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = fin.hashCode()
        result = 31 * result + rsv1.hashCode()
        result = 31 * result + rsv2.hashCode()
        result = 31 * result + rsv3.hashCode()
        result = 31 * result + opcode.hashCode()
        result = 31 * result + masked.hashCode()
        result = 31 * result + (maskingKey?.hashCode() ?: 0)
        result = 31 * result + payload.contentHashCode()
        return result
    }
}
