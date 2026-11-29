package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `HEADERS` (+ any `CONTINUATION`) frame event.
 */
data class KNodeHttp2HeadersEvent(
    val streamId: Int,
    val headers: List<KNodeHttp2Header>,
    val endStream: Boolean,
    val exclusive: Boolean = false,
    val streamDependency: Int = 0,
    val weight: Int = 16
) : KNodeHttp2Event
