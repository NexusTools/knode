package com.nexustools.knode.websockets.common

/**
 * WebSocket connection lifecycle states matching RFC 6455 and WHATWG WebSocket `readyState`.
 */
enum class WsReadyState(val value: Int) {
    CONNECTING(0),
    OPEN(1),
    CLOSING(2),
    CLOSED(3)
}
