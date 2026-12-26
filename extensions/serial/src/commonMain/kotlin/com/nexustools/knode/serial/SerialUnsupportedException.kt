package com.nexustools.knode.serial

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException

/**
 * Thrown when serial port access is genuinely unsupported on the active platform or runtime.
 */
open class SerialUnsupportedException(
    message: String,
    cause: Throwable? = null
) : KNodeUnsupportedCapabilityException("serial", message, cause) {
    override val code: String = SerialException.NOT_SUPPORTED_ERROR
}
