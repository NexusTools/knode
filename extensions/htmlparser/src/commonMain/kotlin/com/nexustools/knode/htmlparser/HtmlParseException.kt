package com.nexustools.knode.htmlparser

import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised for invalid parser usage, stream/state failures, or malformed DOM mutations.
 */
class HtmlParseException(
    override val message: String,
    override val cause: Throwable? = null,
    override val code: String = "ERR_HTMLPARSER"
) : KNodeException(message = message, cause = cause, code = code)
