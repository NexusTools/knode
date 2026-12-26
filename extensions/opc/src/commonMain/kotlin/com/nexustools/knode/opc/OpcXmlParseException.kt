package com.nexustools.knode.opc

/**
 * Raised when an OPC XML part (`[Content_Types].xml`, `.rels`, or user XML part) fails parsing or validation.
 */
class OpcXmlParseException(
    message: String,
    cause: Throwable? = null
) : OpcException(message = message, cause = cause, code = "ERR_OPC_XML_PARSE")
