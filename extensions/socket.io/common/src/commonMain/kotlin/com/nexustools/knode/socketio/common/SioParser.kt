package com.nexustools.knode.socketio.common

/**
 * Socket.IO v4 packet encoder and parser with binary `_placeholder` extraction and validation.
 */
object SioParser {
    const val PROTOCOL_VERSION: Int = 5

    fun encode(packet: SioPacket): SioEncodedPacket {
        val buffers = ArrayList<ByteArray>()
        val normalizedData = if (packet.data != null) {
            SioBinaryReconstructor.deconstructValue(packet.data, buffers)
        } else {
            null
        }

        val wireType = when (packet.type) {
            SioPacketType.EVENT -> if (buffers.isNotEmpty()) SioPacketType.BINARY_EVENT else SioPacketType.EVENT
            SioPacketType.ACK -> if (buffers.isNotEmpty()) SioPacketType.BINARY_ACK else SioPacketType.ACK
            else -> {
                if (buffers.isNotEmpty()) {
                    throw SioException(
                        message = "Socket.IO packet type ${packet.type} cannot contain binary attachments",
                        code = "ERR_SOCKETIO_UNSUPPORTED_BINARY"
                    )
                }
                packet.type
            }
        }

        val sb = StringBuilder()
        sb.append(wireType.code)

        if (wireType.isBinary) {
            sb.append(buffers.size).append('-')
        }

        val ns = normalizeNamespace(packet.namespace)
        if (ns != "/") {
            sb.append(ns).append(',')
        }

        if (packet.id != null) {
            sb.append(packet.id)
        }

        if (normalizedData != null) {
            sb.append(SioJson.stringify(normalizedData))
        }

        return SioEncodedPacket(
            textFrame = sb.toString(),
            binaryAttachments = buffers
        )
    }

    fun encodeConnect(namespace: String = "/", auth: Map<String, Any?>? = null): SioEncodedPacket =
        encode(
            SioPacket(
                type = SioPacketType.CONNECT,
                namespace = normalizeNamespace(namespace),
                data = auth?.takeIf { it.isNotEmpty() }
            )
        )

    fun encodeDisconnect(namespace: String = "/"): SioEncodedPacket =
        encode(
            SioPacket(
                type = SioPacketType.DISCONNECT,
                namespace = normalizeNamespace(namespace)
            )
        )

    fun encodeEvent(
        event: String,
        args: List<Any?> = emptyList(),
        namespace: String = "/",
        ackId: Int? = null
    ): SioEncodedPacket {
        val payload = ArrayList<Any?>(1 + args.size)
        payload.add(event)
        payload.addAll(args)
        return encode(
            SioPacket(
                type = SioPacketType.EVENT,
                namespace = normalizeNamespace(namespace),
                id = ackId,
                data = payload
            )
        )
    }

    fun encodeAck(
        ackId: Int,
        args: List<Any?> = emptyList(),
        namespace: String = "/"
    ): SioEncodedPacket =
        encode(
            SioPacket(
                type = SioPacketType.ACK,
                namespace = normalizeNamespace(namespace),
                id = ackId,
                data = args
            )
        )

    fun encodeConnectError(
        message: String,
        namespace: String = "/",
        extraData: Map<String, Any?>? = null
    ): SioEncodedPacket {
        val payload = LinkedHashMap<String, Any?>()
        payload["message"] = message
        if (extraData != null) {
            payload["data"] = extraData
        }
        return encode(
            SioPacket(
                type = SioPacketType.CONNECT_ERROR,
                namespace = normalizeNamespace(namespace),
                data = payload
            )
        )
    }

    fun decode(encoded: String): SioPacket {
        val packet = decodeHeader(encoded)
        if (packet.attachments > 0) {
            throw SioException(
                message = "Packet requires ${packet.attachments} binary attachment(s); use SioDecoder",
                code = "ERR_SOCKETIO_MISSING_ATTACHMENT"
            )
        }
        return packet
    }

    fun decodeHeader(encoded: String): SioPacket {
        if (encoded.isEmpty()) {
            throw SioException("Cannot decode empty Socket.IO packet", code = "ERR_SOCKETIO_EMPTY_PACKET")
        }
        var cursor = 0
        val typeChar = encoded[cursor++]
        if (typeChar !in '0'..'6') {
            throw SioException("Invalid Socket.IO packet type char '$typeChar'", code = "ERR_SOCKETIO_UNKNOWN_PACKET_TYPE")
        }
        val type = SioPacketType.fromCode(typeChar - '0')

        var attachments = 0
        if (type.isBinary) {
            val dashIdx = encoded.indexOf('-', cursor)
            if (dashIdx <= cursor) {
                throw SioException("Binary Socket.IO packet missing attachment count before '-'", code = "ERR_SOCKETIO_INVALID_FORMAT")
            }
            val countStr = encoded.substring(cursor, dashIdx)
            attachments = countStr.toIntOrNull()
                ?: throw SioException("Invalid Socket.IO attachment count '$countStr'", code = "ERR_SOCKETIO_INVALID_FORMAT")
            if (attachments <= 0) {
                throw SioException("Binary Socket.IO packet must declare positive attachments, got $attachments", code = "ERR_SOCKETIO_INVALID_FORMAT")
            }
            cursor = dashIdx + 1
        }

        var namespace = "/"
        if (cursor < encoded.length && encoded[cursor] == '/') {
            val commaIdx = encoded.indexOf(',', cursor)
            if (commaIdx < 0) {
                throw SioException("Socket.IO packet namespace must terminate with ',' in '$encoded'", code = "ERR_SOCKETIO_INVALID_NAMESPACE")
            }
            namespace = encoded.substring(cursor, commaIdx)
            cursor = commaIdx + 1
        }

        var id: Int? = null
        val idStart = cursor
        while (cursor < encoded.length && encoded[cursor] in '0'..'9') {
            cursor++
        }
        if (cursor > idStart) {
            val idStr = encoded.substring(idStart, cursor)
            id = idStr.toIntOrNull()
                ?: throw SioException("Invalid Socket.IO ack ID '$idStr'", code = "ERR_SOCKETIO_INVALID_ACK_ID")
        }

        val data: Any? = if (cursor < encoded.length) {
            SioJson.parse(encoded.substring(cursor))
        } else {
            null
        }

        validateDecodedPayload(type, data)

        return SioPacket(
            type = type,
            namespace = namespace,
            id = id,
            data = data,
            attachments = attachments
        )
    }

    fun normalizeNamespace(namespace: String): String {
        val trimmed = namespace.trim()
        if (trimmed.isEmpty() || trimmed == "/") return "/"
        return if (trimmed.startsWith("/")) trimmed else "/$trimmed"
    }

    private fun validateDecodedPayload(type: SioPacketType, data: Any?) {
        when (type) {
            SioPacketType.EVENT, SioPacketType.BINARY_EVENT -> {
                if (data !is List<*> || data.isEmpty() || data[0] !is String) {
                    throw SioException(
                        message = "Socket.IO $type payload must be a JSON array starting with an event name string",
                        code = "ERR_SOCKETIO_INVALID_PAYLOAD"
                    )
                }
            }
            SioPacketType.ACK, SioPacketType.BINARY_ACK -> {
                if (data !is List<*>) {
                    throw SioException(
                        message = "Socket.IO $type payload must be a JSON array",
                        code = "ERR_SOCKETIO_INVALID_PAYLOAD"
                    )
                }
            }
            SioPacketType.CONNECT, SioPacketType.CONNECT_ERROR -> {
                if (data != null && data !is Map<*, *>) {
                    throw SioException(
                        message = "Socket.IO $type payload must be a JSON object if present",
                        code = "ERR_SOCKETIO_INVALID_PAYLOAD"
                    )
                }
            }
            SioPacketType.DISCONNECT -> {
                if (data != null) {
                    throw SioException(
                        message = "Socket.IO DISCONNECT packet must not carry payload",
                        code = "ERR_SOCKETIO_INVALID_PAYLOAD"
                    )
                }
            }
        }
    }
}
