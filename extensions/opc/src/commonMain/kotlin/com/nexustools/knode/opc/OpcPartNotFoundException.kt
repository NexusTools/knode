package com.nexustools.knode.opc

/**
 * Raised when a requested part URI does not exist in an [OpcPackage].
 */
class OpcPartNotFoundException(
    val partUri: String,
    message: String = "OPC part not found: $partUri"
) : OpcException(message = message, code = "ERR_OPC_PART_NOT_FOUND")
