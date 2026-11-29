package com.nexustools.knode.websockets.common

/**
 * Decoded, reassembled, and optionally decompressed WebSocket message or control event
 * emitted by [WsMessageAssembler].
 */
sealed class WsDecodedEvent {
    data class Text(val text: String) : WsDecodedEvent()

    data class Binary(val bytes: ByteArray) : WsDecodedEvent() {
        override fun equals(other: Any?): Boolean =
            other is Binary && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = bytes.contentHashCode()
    }

    data class Ping(val payload: ByteArray) : WsDecodedEvent() {
        override fun equals(other: Any?): Boolean =
            other is Ping && payload.contentEquals(other.payload)

        override fun hashCode(): Int = payload.contentHashCode()
    }

    data class Pong(val payload: ByteArray) : WsDecodedEvent() {
        override fun equals(other: Any?): Boolean =
            other is Pong && payload.contentEquals(other.payload)

        override fun hashCode(): Int = payload.contentHashCode()
    }

    data class Close(val code: Int, val reason: String) : WsDecodedEvent()
}
