package com.nexustools.knode.webrtc

import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised on WebRTC peer connection, data channel, ICE, DTLS, or SCTP errors.
 */
open class WebRtcException(
    message: String,
    code: String = "ERR_WEBRTC_INVALID_STATE",
    cause: Throwable? = null
) : KNodeException(message = message, code = code, cause = cause)
