package com.nexustools.knode.wifi

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

/**
 * Thrown when Wi-Fi scanning capabilities are genuinely unsupported on the active platform or runtime.
 */
open class WifiUnsupportedException(
    message: String,
    cause: Throwable? = null
) : KNodeUnsupportedCapabilityException("wifi", message, cause) {
    override val code: String = WifiException.NOT_SUPPORTED_ERROR
}
