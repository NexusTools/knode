package com.nexustools.knode.system.http

/**
 * Parsed HTTP/1.1 request start-line and header block.
 */
data class KNodeHttp1RequestHead(
    val method: String,
    val target: String,
    val httpVersion: String,
    val headers: List<KNodeHttp1Header>,
    val isChunked: Boolean,
    val contentLength: Long?
)
