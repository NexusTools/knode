package com.nexustools.knode.websockets.common

/**
 * RFC 6455 section 5.2 WebSocket frame opcodes.
 */
enum class WsOpcode(val code: Int) {
    CONTINUATION(0x0),
    TEXT(0x1),
    BINARY(0x2),
    CLOSE(0x8),
    PING(0x9),
    PONG(0xA);

    val isControl: Boolean
        get() = (code and 0x08) != 0

    val isData: Boolean
        get() = !isControl

    companion object {
        fun fromCode(code: Int): WsOpcode? = when (code) {
            0x0 -> CONTINUATION
            0x1 -> TEXT
            0x2 -> BINARY
            0x8 -> CLOSE
            0x9 -> PING
            0xA -> PONG
            else -> null
        }
    }
}
