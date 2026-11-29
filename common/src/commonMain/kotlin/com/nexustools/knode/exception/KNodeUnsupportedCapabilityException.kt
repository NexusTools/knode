package com.nexustools.knode.exception

/**
 * Raised when a capability is genuinely unsupported on the active target or runtime configuration.
 */
open class KNodeUnsupportedCapabilityException(
    val capability: String,
    message: String = "Unsupported capability: $capability",
    cause: Throwable? = null
) : KNodeException(message, cause, "ERR_UNSUPPORTED_CAPABILITY")
