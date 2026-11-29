package com.nexustools.knode.system.http

/**
 * Emitted when a complete HTTP/1.1 request start-line and header section have been parsed.
 */
data class KNodeHttp1RequestHeadEvent(
    val head: KNodeHttp1RequestHead
) : KNodeHttp1ParseEvent
