package com.nexustools.knode.model

/**
 * Server creation options for `net.createServer`.
 */
data class KNodeNetServerOptions(
    val allowHalfOpen: Boolean = false,
    val pauseOnConnect: Boolean = false,
    val noDelay: Boolean = false,
    val keepAlive: Boolean = false,
    val keepAliveInitialDelayMs: Long = 0L
)
