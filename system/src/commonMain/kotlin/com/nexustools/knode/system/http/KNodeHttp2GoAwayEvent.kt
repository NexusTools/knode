package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `GOAWAY` frame event.
 */
class KNodeHttp2GoAwayEvent(
    val lastStreamId: Int,
    val errorCode: Long,
    val debugData: ByteArray
) : KNodeHttp2Event
