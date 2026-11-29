package com.nexustools.knode.system.http

/**
 * Emitted when HTTP/1.1 chunked trailer headers follow the terminal zero-length chunk.
 */
data class KNodeHttp1TrailersEvent(
    val trailers: List<KNodeHttp1Header>
) : KNodeHttp1ParseEvent
