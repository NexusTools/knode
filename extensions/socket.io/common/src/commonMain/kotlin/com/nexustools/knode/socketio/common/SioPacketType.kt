package com.nexustools.knode.socketio.common

/**
 * Socket.IO v4 wire packet types.
 */
enum class SioPacketType(val code: Int) {
    CONNECT(0),
    DISCONNECT(1),
    EVENT(2),
    ACK(3),
    CONNECT_ERROR(4),
    BINARY_EVENT(5),
    BINARY_ACK(6);

    val isBinary: Boolean
        get() = this == BINARY_EVENT || this == BINARY_ACK

    companion object {
        fun fromCode(code: Int): SioPacketType =
            entries.firstOrNull { it.code == code }
                ?: throw SioException(
                    message = "Unknown Socket.IO v4 packet type: $code",
                    code = "ERR_SOCKETIO_UNKNOWN_PACKET_TYPE"
                )
    }
}
