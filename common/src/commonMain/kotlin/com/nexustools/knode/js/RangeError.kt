package com.nexustools.knode.js

/**
 * JavaScript `RangeError` representation.
 */
open class RangeError(
    override val message: String = "",
    override val cause: Throwable? = null,
    override val code: String? = "ERR_RANGE_ERROR"
) : JsError(message = message, cause = cause, name = "RangeError", code = code)
