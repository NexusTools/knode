package com.nexustools.knode.socketio.common

import com.nexustools.knode.exception.KNodeException

/**
 * Exception raised on Engine.IO v4 / Socket.IO v4 protocol, parser, transport,
 * handshake, namespace, or acknowledgement failures.
 */
open class SioException(
    message: String,
    override val code: String = "ERR_SOCKETIO_PROTOCOL",
    val data: Any? = null,
    cause: Throwable? = null
) : KNodeException(message, code = code, cause = cause)
