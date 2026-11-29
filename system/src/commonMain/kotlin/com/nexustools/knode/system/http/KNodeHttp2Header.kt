package com.nexustools.knode.system.http

/**
 * HTTP/2 header pair with optional HPACK never-indexed sensitivity flag.
 */
data class KNodeHttp2Header(
    val name: String,
    val value: String,
    val sensitive: Boolean = false
)
