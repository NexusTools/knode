package com.nexustools.knode.websockets.common

import com.nexustools.knode.exception.KNodeException

/**
 * Typed protocol, handshake, framing, or compression error raised by WebSocket components.
 */
class WsException(
    override val message: String,
    val closeCode: Int? = null,
    val httpStatusCode: Int? = null,
    override val code: String? = null,
    override val cause: Throwable? = null
) : KNodeException(message = message, cause = cause, code = code)
