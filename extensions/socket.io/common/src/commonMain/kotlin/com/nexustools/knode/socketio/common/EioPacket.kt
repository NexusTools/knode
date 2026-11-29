package com.nexustools.knode.socketio.common

/**
 * Decoded or outbound Engine.IO v4 packet.
 */
data class EioPacket(
    val type: EioPacketType,
    val textData: String? = null,
    val binaryData: ByteArray? = null
) {
    val isBinary: Boolean
        get() = binaryData != null

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EioPacket) return false
        if (type != other.type) return false
        if (textData != other.textData) return false
        if (binaryData == null && other.binaryData == null) return true
        if (binaryData == null || other.binaryData == null) return false
        return binaryData.contentEquals(other.binaryData)
    }

    override fun hashCode(): Int {
        var result = type.hashCode()
        result = 31 * result + (textData?.hashCode() ?: 0)
        result = 31 * result + (binaryData?.contentHashCode() ?: 0)
        return result
    }

    companion object {
        fun simple(type: EioPacketType): EioPacket = EioPacket(type = type)

        fun text(type: EioPacketType, data: String): EioPacket =
            EioPacket(type = type, textData = data)

        fun message(text: String): EioPacket =
            EioPacket(type = EioPacketType.MESSAGE, textData = text)

        fun binaryMessage(bytes: ByteArray): EioPacket =
            EioPacket(type = EioPacketType.MESSAGE, binaryData = bytes)

        fun ping(probe: String? = null): EioPacket =
            EioPacket(type = EioPacketType.PING, textData = probe)

        fun pong(probe: String? = null): EioPacket =
            EioPacket(type = EioPacketType.PONG, textData = probe)
    }
}
