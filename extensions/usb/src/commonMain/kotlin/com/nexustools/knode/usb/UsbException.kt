package com.nexustools.knode.usb

import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised by USB operations and platform providers, carrying a W3C-compatible
 * [errorName] (such as `"NotFoundError"`, `"NotSupportedError"`, `"InvalidStateError"`,
 * `"NetworkError"`, `"SecurityError"`, or `"TypeError"`).
 */
open class UsbException(
    val errorName: String,
    message: String,
    cause: Throwable? = null
) : KNodeException(message, cause, code = errorName) {
    companion object {
        const val NOT_FOUND_ERROR: String = "NotFoundError"
        const val NOT_SUPPORTED_ERROR: String = "NotSupportedError"
        const val INVALID_STATE_ERROR: String = "InvalidStateError"
        const val NETWORK_ERROR: String = "NetworkError"
        const val SECURITY_ERROR: String = "SecurityError"
        const val NOT_ALLOWED_ERROR: String = "NotAllowedError"
        const val TYPE_ERROR: String = "TypeError"
    }
}
