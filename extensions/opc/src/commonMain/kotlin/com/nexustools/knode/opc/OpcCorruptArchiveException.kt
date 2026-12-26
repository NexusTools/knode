package com.nexustools.knode.opc

/**
 * Raised when a ZIP/OPC container is structurally malformed, truncated, fails CRC-32 verification,
 * contains unsafe paths (e.g. `..`, leading `/`, NUL bytes), or lacks mandatory OPC metadata.
 */
class OpcCorruptArchiveException(
    message: String,
    cause: Throwable? = null
) : OpcException(message = message, cause = cause, code = "ERR_OPC_CORRUPT_ARCHIVE")
