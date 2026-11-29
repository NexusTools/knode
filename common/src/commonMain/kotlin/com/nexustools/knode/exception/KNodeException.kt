package com.nexustools.knode.exception

/**
 * Base exception for all failures raised by `knode`.
 */
open class KNodeException(
    override val message: String,
    override val cause: Throwable? = null,
    open val code: String? = null
) : RuntimeException(message, cause)
