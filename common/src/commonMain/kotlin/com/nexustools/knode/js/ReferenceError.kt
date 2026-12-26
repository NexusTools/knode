package com.nexustools.knode.js

/**
 * JavaScript `ReferenceError` representation.
 */
open class ReferenceError(
    override val message: String = "",
    override val cause: Throwable? = null,
    override val code: String? = "ERR_REFERENCE_ERROR"
) : JsError(message = message, cause = cause, name = "ReferenceError", code = code)
