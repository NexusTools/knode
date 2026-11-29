package com.nexustools.knode.socketio.common

/**
 * Stateful Socket.IO v4 wire decoder handling both single text packets and multi-frame
 * binary header + attachment sequences.
 */
class SioDecoder {
    private var activeReconstructor: SioBinaryReconstructor? = null

    val isAwaitingBinary: Boolean
        get() = activeReconstructor != null

    fun reset() {
        activeReconstructor = null
    }

    fun addText(encoded: String): SioPacket? {
        if (activeReconstructor != null) {
            throw SioException(
                message = "Received Socket.IO text packet while still expecting binary attachments",
                code = "ERR_SOCKETIO_UNEXPECTED_TEXT"
            )
        }
        val packet = SioParser.decodeHeader(encoded)
        if (packet.attachments > 0) {
            activeReconstructor = SioBinaryReconstructor(packet)
            return null
        }
        return packet
    }

    fun addBinary(binaryData: ByteArray): SioPacket? {
        val reconstructor = activeReconstructor
            ?: throw SioException(
                message = "Received unexpected Socket.IO binary attachment frame",
                code = "ERR_SOCKETIO_UNEXPECTED_BINARY"
            )
        val complete = reconstructor.takeBinary(binaryData)
        if (complete != null) {
            activeReconstructor = null
        }
        return complete
    }

    fun addEnginePacket(packet: EioPacket): SioPacket? {
        if (packet.type != EioPacketType.MESSAGE) return null
        val bin = packet.binaryData
        if (bin != null) {
            return addBinary(bin)
        }
        val txt = packet.textData
            ?: throw SioException("Engine.IO MESSAGE packet missing payload", code = "ERR_SOCKETIO_EMPTY_PACKET")
        return addText(txt)
    }
}
