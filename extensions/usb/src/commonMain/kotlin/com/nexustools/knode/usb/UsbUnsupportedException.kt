package com.nexustools.knode.usb

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

/**
 * Thrown when USB host capabilities are unavailable on the active platform or backend.
 */
open class UsbUnsupportedException(
    message: String,
    cause: Throwable? = null
) : KNodeUnsupportedCapabilityException("usb", message, cause) {
    override val code: String = UsbException.NOT_SUPPORTED_ERROR
}
