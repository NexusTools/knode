package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `PUSH_PROMISE` (+ any `CONTINUATION`) frame event.
 */
data class KNodeHttp2PushPromiseEvent(
    val streamId: Int,
    val promisedStreamId: Int,
    val headers: List<KNodeHttp2Header>
) : KNodeHttp2Event
