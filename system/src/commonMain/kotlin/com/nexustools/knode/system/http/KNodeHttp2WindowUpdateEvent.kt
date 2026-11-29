package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `WINDOW_UPDATE` frame event.
 */
data class KNodeHttp2WindowUpdateEvent(
    val streamId: Int,
    val windowSizeIncrement: Int
) : KNodeHttp2Event
