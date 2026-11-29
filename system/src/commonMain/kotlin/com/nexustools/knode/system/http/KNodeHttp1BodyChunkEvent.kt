package com.nexustools.knode.system.http

/**
 * Emitted for each decoded HTTP/1.1 body slice (chunked or Content-Length or close-delimited).
 */
class KNodeHttp1BodyChunkEvent(
    val data: ByteArray
) : KNodeHttp1ParseEvent
