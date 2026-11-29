package com.nexustools.knode.websockets.server

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Inbound WebSocket message received on a [WebSocketConnection].
 */
data class WebSocketServerMessage(
    val isBinary: Boolean,
    val data: KNodeBuffer,
    val text: String? = null
) {
    fun asText(): String = text ?: data.toString(KNodeBufferEncoding.UTF8)

    fun asByteArray(): ByteArray = data.toByteArray()

    companion object {
        fun text(value: String): WebSocketServerMessage =
            WebSocketServerMessage(
                isBinary = false,
                data = KNodeBuffer.from(value, KNodeBufferEncoding.UTF8),
                text = value
            )

        fun binary(bytes: ByteArray): WebSocketServerMessage =
            WebSocketServerMessage(
                isBinary = true,
                data = KNodeBuffer.wrap(bytes),
                text = null
            )
    }
}
