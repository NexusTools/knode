package com.nexustools.knode.js

/**
 * JavaScript `SyntaxError` representation.
 */
open class SyntaxError(
    override val message: String = "",
    override val cause: Throwable? = null,
    override val code: String? = "ERR_SYNTAX_ERROR"
) : JsError(message = message, cause = cause, name = "SyntaxError", code = code)
