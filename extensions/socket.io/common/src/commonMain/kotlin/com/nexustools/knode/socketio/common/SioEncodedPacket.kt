package com.nexustools.knode.socketio.common

/**
 * Wire representation of an encoded Socket.IO v4 packet consisting of a primary UTF-8 text header
 * frame and zero or more binary attachment frames.
 */
data class SioEncodedPacket(
    val textFrame: String,
    val binaryAttachments: List<ByteArray> = emptyList()
) {
    val isBinary: Boolean
        get() = binaryAttachments.isNotEmpty()
}
