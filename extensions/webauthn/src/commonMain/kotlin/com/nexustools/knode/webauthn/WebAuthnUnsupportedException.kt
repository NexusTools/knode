package com.nexustools.knode.webauthn

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

/**
 * Typed exception thrown when a WebAuthn operation is unsupported, cancelled, or fails validation.
 */
open class WebAuthnUnsupportedException(
    val errorName: String = NOT_SUPPORTED_ERROR,
    val backendName: String = "webauthn",
    message: String = "WebAuthn operation failed ($errorName) on '$backendName'.",
    cause: Throwable? = null
) : KNodeUnsupportedCapabilityException(
    capability = "webauthn",
    message = message,
    cause = cause
) {
    companion object {
        const val NOT_SUPPORTED_ERROR: String = "NotSupportedError"
        const val NOT_ALLOWED_ERROR: String = "NotAllowedError"
        const val INVALID_STATE_ERROR: String = "InvalidStateError"
        const val SECURITY_ERROR: String = "SecurityError"
        const val ABORT_ERROR: String = "AbortError"
        const val TYPE_ERROR: String = "TypeError"
        const val UNKNOWN_ERROR: String = "UnknownError"
    }
}
