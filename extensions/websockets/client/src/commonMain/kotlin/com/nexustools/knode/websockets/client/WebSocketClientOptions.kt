package com.nexustools.knode.websockets.client

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions
import com.nexustools.knode.websockets.common.WsDeflateConfig
import com.nexustools.knode.websockets.common.WsFrameParser

/**
 * Configuration options for [WebSocketClient].
 */
data class WebSocketClientOptions(
    val url: String = "",
    val protocols: List<String> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    val origin: String? = null,
    val perMessageDeflate: WsDeflateConfig = WsDeflateConfig(),
    val maxPayloadBytes: Long = WsFrameParser.DEFAULT_MAX_PAYLOAD_BYTES,
    val fragmentThresholdBytes: Int = 0,
    val handshakeTimeoutMs: Long = 10_000L,
    val closeTimeoutMs: Long = 5_000L,
    val pingIntervalMs: Long = 0L,
    val pingTimeoutMs: Long = 0L,
    val autoPong: Boolean = true,
    val highWaterMarkBytes: Int = 65_536,
    val followRedirects: Boolean = true,
    val maxRedirects: Int = 5,
    val tlsOptions: KNodeTlsConnectOptions? = null,
    val loop: KNodeEventLoop? = null
) {
    init {
        if (maxPayloadBytes <= 0L) {
            throw IllegalArgumentException("maxPayloadBytes must be positive, got $maxPayloadBytes")
        }
        if (fragmentThresholdBytes < 0) {
            throw IllegalArgumentException("fragmentThresholdBytes must be >= 0, got $fragmentThresholdBytes")
        }
        if (handshakeTimeoutMs < 0L) {
            throw IllegalArgumentException("handshakeTimeoutMs must be >= 0, got $handshakeTimeoutMs")
        }
        if (closeTimeoutMs < 0L) {
            throw IllegalArgumentException("closeTimeoutMs must be >= 0, got $closeTimeoutMs")
        }
        if (highWaterMarkBytes <= 0) {
            throw IllegalArgumentException("highWaterMarkBytes must be positive, got $highWaterMarkBytes")
        }
    }
}
