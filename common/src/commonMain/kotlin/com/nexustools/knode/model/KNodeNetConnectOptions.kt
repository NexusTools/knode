package com.nexustools.knode.model

/**
 * Connection options for `net.connect`.
 */
data class KNodeNetConnectOptions(
    val port: Int = 0,
    val host: String = "127.0.0.1",
    val path: String? = null,
    val localAddress: String? = null,
    val localPort: Int? = null,
    val family: Int = 0,
    val noDelay: Boolean = false,
    val keepAlive: Boolean = false,
    val keepAliveInitialDelayMs: Long = 0L,
    val timeoutMs: Long = 0L,
    val allowHalfOpen: Boolean = false
)
