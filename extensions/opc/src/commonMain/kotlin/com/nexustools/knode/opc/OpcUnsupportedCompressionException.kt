package com.nexustools.knode.opc

/**
 * Raised when reading or writing a ZIP/OPC entry whose compression method is not supported.
 */
class OpcUnsupportedCompressionException(
    val compressionMethod: Int,
    message: String = "Unsupported ZIP/OPC compression method: $compressionMethod"
) : OpcException(message = message, code = "ERR_OPC_UNSUPPORTED_COMPRESSION")
