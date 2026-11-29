package com.nexustools.knode.model

/**
 * Configuration options for `http.createServer`.
 */
data class KNodeHttpServerOptions(
    val keepAliveTimeoutMs: Long = 5000L,
    val headersTimeoutMs: Long = 60000L,
    val requestTimeoutMs: Long = 300000L,
    val maxHeaderSize: Int = 16384
)
