package com.nexustools.knode.socketio.common

/**
 * Engine.IO v4 wire packet types.
 */
enum class EioPacketType(val wireCode: Char) {
    OPEN('0'),
    CLOSE('1'),
    PING('2'),
    PONG('3'),
    MESSAGE('4'),
    UPGRADE('5'),
    NOOP('6');

    companion object {
        fun fromWireCode(code: Char): EioPacketType =
            entries.firstOrNull { it.wireCode == code }
                ?: throw SioException(
                    message = "Unknown Engine.IO v4 packet type code: '$code'",
                    code = "ERR_EIO_UNKNOWN_PACKET_TYPE"
                )
    }
}
