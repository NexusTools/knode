package com.nexustools.knode.daemon

import com.nexustools.knode.exception.KNodeException

/**
 * Exception raised for unsupported or invalid `:extensions:daemon` operations on the active target.
 */
open class DaemonUnsupportedException(
    message: String,
    cause: Throwable? = null,
    override val code: String = "ERR_DAEMON_UNSUPPORTED"
) : KNodeException(message, cause, code)
