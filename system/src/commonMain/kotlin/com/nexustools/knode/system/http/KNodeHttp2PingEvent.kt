package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `PING` or `PING ACK` frame event.
 */
class KNodeHttp2PingEvent(
    val ack: Boolean,
    val opaqueData: ByteArray
) : KNodeHttp2Event
