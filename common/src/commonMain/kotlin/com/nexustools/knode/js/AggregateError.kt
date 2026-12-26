package com.nexustools.knode.js

/**
 * JavaScript `AggregateError` representation holding multiple wrapped errors.
 */
open class AggregateError(
    val errors: List<Throwable>,
    override val message: String = "",
    override val cause: Throwable? = null,
    override val code: String? = "ERR_AGGREGATE_ERROR"
) : JsError(message = message, cause = cause, name = "AggregateError", code = code)
