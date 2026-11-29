package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `DATA` frame payload event.
 */
class KNodeHttp2DataEvent(
    val streamId: Int,
    val data: ByteArray,
    val endStream: Boolean
) : KNodeHttp2Event
