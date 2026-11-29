package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `RST_STREAM` frame event.
 */
data class KNodeHttp2RstStreamEvent(
    val streamId: Int,
    val errorCode: Long
) : KNodeHttp2Event
