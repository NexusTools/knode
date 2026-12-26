package com.nexustools.knode.js

/**
 * JavaScript `TypeError` representation.
 */
open class TypeError(
    override val message: String = "",
    override val cause: Throwable? = null,
    override val code: String? = "ERR_TYPE_ERROR"
) : JsError(message = message, cause = cause, name = "TypeError", code = code)
