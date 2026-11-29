package com.nexustools.knode.socketio.common

import com.nexustools.knode.buffer.KNodeBuffer

/**
 * Extracts binary payloads (`KNodeBuffer` / `ByteArray`) into Socket.IO `{"_placeholder":true,"num":N}`
 * descriptors and reconstructs complete packets once trailing binary attachments arrive.
 */
class SioBinaryReconstructor(
    val headerPacket: SioPacket
) {
    private val buffers = ArrayList<ByteArray>(headerPacket.attachments)

    val receivedCount: Int
        get() = buffers.size

    val expectedCount: Int
        get() = headerPacket.attachments

    fun takeBinary(binaryData: ByteArray): SioPacket? {
        if (buffers.size >= headerPacket.attachments) {
            throw SioException(
                message = "Received unexpected extra Socket.IO binary attachment (${buffers.size + 1} > ${headerPacket.attachments})",
                code = "ERR_SOCKETIO_EXTRA_ATTACHMENT"
            )
        }
        buffers.add(binaryData)
        if (buffers.size < headerPacket.attachments) {
            return null
        }
        val reconstructedData = reconstructValue(headerPacket.data, buffers)
        return headerPacket.copy(
            data = reconstructedData,
            binaryAttachments = buffers.toList()
        )
    }

    companion object {
        const val KEY_PLACEHOLDER: String = "_placeholder"
        const val KEY_NUM: String = "num"

        fun deconstructValue(value: Any?, buffersOut: MutableList<ByteArray>): Any? {
            return when (value) {
                null, is Boolean, is Number, is String -> value
                is KNodeBuffer -> {
                    val idx = buffersOut.size
                    buffersOut.add(value.toByteArray())
                    placeholderObject(idx)
                }
                is ByteArray -> {
                    val idx = buffersOut.size
                    buffersOut.add(value)
                    placeholderObject(idx)
                }
                is List<*> -> value.map { elem -> deconstructValue(elem, buffersOut) }
                is Array<*> -> value.map { elem -> deconstructValue(elem, buffersOut) }
                is Map<*, *> -> {
                    val out = LinkedHashMap<String, Any?>(value.size)
                    for ((k, v) in value) {
                        out[k?.toString() ?: "null"] = deconstructValue(v, buffersOut)
                    }
                    out
                }
                else -> value.toString()
            }
        }

        fun reconstructValue(value: Any?, buffers: List<ByteArray>): Any? {
            return when (value) {
                is Map<*, *> -> {
                    val isPlaceholder = value[KEY_PLACEHOLDER] == true
                    val num = (value[KEY_NUM] as? Number)?.toInt()
                    if (isPlaceholder && num != null) {
                        if (num < 0 || num >= buffers.size) {
                            throw SioException(
                                message = "Socket.IO binary attachment index $num out of bounds (size=${buffers.size})",
                                code = "ERR_SOCKETIO_MISSING_ATTACHMENT"
                            )
                        }
                        KNodeBuffer.wrap(buffers[num])
                    } else {
                        val out = LinkedHashMap<String, Any?>(value.size)
                        for ((k, v) in value) {
                            out[k?.toString() ?: "null"] = reconstructValue(v, buffers)
                        }
                        out
                    }
                }
                is List<*> -> value.map { elem -> reconstructValue(elem, buffers) }
                else -> value
            }
        }

        private fun placeholderObject(index: Int): Map<String, Any?> =
            linkedMapOf(
                KEY_PLACEHOLDER to true,
                KEY_NUM to index
            )
    }
}
