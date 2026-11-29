package com.nexustools.knode.system.http

/**
 * Parsed HTTP/1.1 status-line and header block.
 */
data class KNodeHttp1ResponseHead(
    val httpVersion: String,
    val statusCode: Int,
    val statusMessage: String,
    val headers: List<KNodeHttp1Header>,
    val isChunked: Boolean,
    val contentLength: Long?
)
