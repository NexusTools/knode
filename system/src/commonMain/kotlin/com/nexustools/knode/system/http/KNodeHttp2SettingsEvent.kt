package com.nexustools.knode.system.http

/**
 * Decoded HTTP/2 `SETTINGS` or `SETTINGS ACK` frame event.
 */
data class KNodeHttp2SettingsEvent(
    val ack: Boolean,
    val parameters: Map<Int, Long>
) : KNodeHttp2Event
