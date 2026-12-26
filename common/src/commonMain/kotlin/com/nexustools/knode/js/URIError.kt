package com.nexustools.knode.js

/**
 * JavaScript `URIError` representation.
 */
open class URIError(
    override val message: String = "",
    override val cause: Throwable? = null,
    override val code: String? = "ERR_URI_MALFORMED"
) : JsError(message = message, cause = cause, name = "URIError", code = code)
