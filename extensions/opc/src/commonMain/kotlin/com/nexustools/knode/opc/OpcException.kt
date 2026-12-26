package com.nexustools.knode.opc

import com.nexustools.knode.exception.KNodeException

/**
 * Base exception for all failures raised by the ECMA-376 Open Packaging Conventions (`opc`) extension.
 */
open class OpcException(
    override val message: String,
    override val cause: Throwable? = null,
    override val code: String = "ERR_OPC"
) : KNodeException(message = message, cause = cause, code = code)
