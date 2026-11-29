package com.nexustools.knode.ipc

import com.nexustools.knode.exception.KNodeException

/**
 * Thrown when IPC framing, transport setup, shared memory setup, descriptor passing,
 * serialization, or delivery fails.
 */
open class IpcException(
    message: String,
    override val code: String = "EIPC",
    cause: Throwable? = null
) : KNodeException(message, cause) {
    constructor(message: String, cause: Throwable?) : this(message, "EIPC", cause)
}
