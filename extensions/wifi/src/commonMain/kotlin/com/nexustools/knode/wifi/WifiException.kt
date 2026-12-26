package com.nexustools.knode.wifi

import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised by Wi-Fi scanning operations and platform providers.
 */
open class WifiException(
    val errorName: String,
    message: String,
    cause: Throwable? = null
) : KNodeException(message, cause, code = errorName) {
    companion object {
        const val NOT_SUPPORTED_ERROR: String = "NotSupportedError"
        const val NOT_FOUND_ERROR: String = "NotFoundError"
        const val INVALID_STATE_ERROR: String = "InvalidStateError"
        const val NETWORK_ERROR: String = "NetworkError"
        const val SECURITY_ERROR: String = "SecurityError"
        const val NOT_ALLOWED_ERROR: String = "NotAllowedError"
    }
}
