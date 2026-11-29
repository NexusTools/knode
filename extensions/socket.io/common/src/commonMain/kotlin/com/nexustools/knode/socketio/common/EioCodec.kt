package com.nexustools.knode.socketio.common

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Engine.IO v4 packet and HTTP long-polling (`\x1e` record separator + `b<base64>`) codec.
 */
object EioCodec {
    const val PROTOCOL_VERSION: Int = 4
    const val PAYLOAD_SEPARATOR: Char = '\u001E'
    const val BINARY_PREFIX: Char = 'b'

    fun encodePacketToString(packet: EioPacket): String {
        val bin = packet.binaryData
        if (bin != null) {
            if (packet.type != EioPacketType.MESSAGE) {
                throw SioException(
                    message = "Only Engine.IO MESSAGE packets may carry binary payloads, got ${packet.type}",
                    code = "ERR_EIO_INVALID_BINARY_PACKET"
                )
            }
            val encodedB64 = KNodeBuffer.wrap(bin).toString(KNodeBufferEncoding.BASE64)
            return "$BINARY_PREFIX$encodedB64"
        }
        return buildString {
            append(packet.type.wireCode)
            val txt = packet.textData
            if (txt != null) {
                append(txt)
            }
        }
    }

    fun encodePacketToWireBytes(packet: EioPacket): ByteArray {
        val bin = packet.binaryData
        if (bin != null) {
            if (packet.type != EioPacketType.MESSAGE) {
                throw SioException(
                    message = "Only Engine.IO MESSAGE packets may carry binary payloads, got ${packet.type}",
                    code = "ERR_EIO_INVALID_BINARY_PACKET"
                )
            }
            return bin
        }
        return encodePacketToString(packet).encodeToByteArray()
    }

    fun decodePacket(encoded: String): EioPacket {
        if (encoded.isEmpty()) {
            throw SioException("Cannot decode empty Engine.IO packet", code = "ERR_EIO_EMPTY_PACKET")
        }
        if (encoded[0] == BINARY_PREFIX) {
            val b64 = encoded.substring(1)
            val decoded = KNodeBuffer.from(b64, KNodeBufferEncoding.BASE64).toByteArray()
            return EioPacket(type = EioPacketType.MESSAGE, binaryData = decoded)
        }
        val type = EioPacketType.fromWireCode(encoded[0])
        val text = if (encoded.length > 1) encoded.substring(1) else null
        return EioPacket(type = type, textData = text)
    }

    fun decodeBinaryPacket(data: ByteArray): EioPacket =
        EioPacket(type = EioPacketType.MESSAGE, binaryData = data)

    fun decodeBinaryPacket(buffer: KNodeBuffer): EioPacket =
        EioPacket(type = EioPacketType.MESSAGE, binaryData = buffer.toByteArray())

    fun encodePayload(packets: List<EioPacket>): String {
        if (packets.isEmpty()) return ""
        val sb = StringBuilder()
        for (i in packets.indices) {
            if (i > 0) sb.append(PAYLOAD_SEPARATOR)
            sb.append(encodePacketToString(packets[i]))
        }
        return sb.toString()
    }

    fun decodePayload(encodedPayload: String): List<EioPacket> {
        if (encodedPayload.isEmpty()) return emptyList()
        val rawSegments = encodedPayload.split(PAYLOAD_SEPARATOR)
        val out = ArrayList<EioPacket>(rawSegments.size)
        for (segment in rawSegments) {
            if (segment.isEmpty()) {
                throw SioException(
                    message = "Invalid empty Engine.IO packet segment inside batch payload",
                    code = "ERR_EIO_INVALID_BATCH_PAYLOAD"
                )
            }
            out.add(decodePacket(segment))
        }
        return out
    }
}
