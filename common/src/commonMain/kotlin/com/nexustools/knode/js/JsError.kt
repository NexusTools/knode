package com.nexustools.knode.js

import com.nexustools.knode.exception.KNodeException

/**
 * Base JavaScript `Error` hierarchy extending [KNodeException].
 */
open class JsError(
    override val message: String = "",
    override val cause: Throwable? = null,
    val name: String = "Error",
    override val code: String? = null
) : KNodeException(message = message, cause = cause, code = code)
