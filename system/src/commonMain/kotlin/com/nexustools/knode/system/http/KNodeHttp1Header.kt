package com.nexustools.knode.system.http

/**
 * Single HTTP/1.1 or HTTP/2 header entry preserving original wire field casing.
 */
data class KNodeHttp1Header(
    val name: String,
    val value: String
)
