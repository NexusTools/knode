package com.nexustools.knode.exception

/**
 * Raised when an async operation is cancelled via [com.nexustools.knode.events.KNodeAbortSignal].
 */
open class KNodeAbortError(
    val reason: Any? = null,
    message: String = formatAbortMessage(reason),
    cause: Throwable? = reason as? Throwable
) : KNodeException(message, cause, "ABORT_ERR")

private fun formatAbortMessage(reason: Any?): String = when (reason) {
    null -> "The operation was aborted"
    is Throwable -> reason.message ?: reason.toString()
    else -> reason.toString()
}
