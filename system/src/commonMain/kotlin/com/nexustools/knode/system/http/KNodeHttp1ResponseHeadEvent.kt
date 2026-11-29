package com.nexustools.knode.system.http

/**
 * Emitted when a complete HTTP/1.1 status-line and header section have been parsed.
 */
data class KNodeHttp1ResponseHeadEvent(
    val head: KNodeHttp1ResponseHead
) : KNodeHttp1ParseEvent
