package com.nexustools.knode.express

import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised by `:extensions:express` on invalid configuration, routing errors,
 * or request/response lifecycle violations.
 */
class ExpressException(
    message: String,
    val statusCode: Int = 500,
    code: String = "ERR_EXPRESS",
    cause: Throwable? = null
) : KNodeException(message, code = code, cause = cause)
