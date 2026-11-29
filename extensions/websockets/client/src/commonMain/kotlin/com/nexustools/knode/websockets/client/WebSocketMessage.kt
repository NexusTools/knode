package com.nexustools.knode.websockets.client

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding

/**
 * Inbound WebSocket message received by [WebSocketClient].
 */
data class WebSocketMessage(
    val isBinary: Boolean,
    val data: KNodeBuffer,
    val text: String? = null
) {
    fun asText(): String = text ?: data.toString(KNodeBufferEncoding.UTF8)

    fun asByteArray(): ByteArray = data.toByteArray()

    companion object {
        fun text(value: String): WebSocketMessage =
            WebSocketMessage(
                isBinary = false,
                data = KNodeBuffer.from(value, KNodeBufferEncoding.UTF8),
                text = value
            )

        fun binary(bytes: ByteArray): WebSocketMessage =
            WebSocketMessage(
                isBinary = true,
                data = KNodeBuffer.wrap(bytes),
                text = null
            )

        fun binary(buffer: KNodeBuffer): WebSocketMessage =
            WebSocketMessage(
                isBinary = true,
                data = buffer,
                text = null
            )
    }
}
