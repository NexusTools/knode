package com.nexustools.knode.websockets.server

import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.websockets.common.WsDeflateConfig
import com.nexustools.knode.websockets.common.WsFrameParser

/**
 * Configuration options for [WebSocketServer].
 */
data class WebSocketServerOptions(
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val path: String? = null,
    val noServer: Boolean = false,
    val httpServer: KNodeHttpServer? = null,
    val tlsOptions: KNodeTlsOptions? = null,
    val protocols: List<String> = emptyList(),
    val selectProtocol: ((List<String>) -> String?)? = null,
    val verifyClient: ((WebSocketUpgradeRequest) -> Boolean)? = null,
    val perMessageDeflate: WsDeflateConfig = WsDeflateConfig(),
    val maxPayloadBytes: Long = WsFrameParser.DEFAULT_MAX_PAYLOAD_BYTES,
    val fragmentThresholdBytes: Int = 0,
    val clientTracking: Boolean = true,
    val backlog: Int = 511,
    val pingIntervalMs: Long = 0L,
    val pingTimeoutMs: Long = 0L,
    val autoPong: Boolean = true,
    val closeTimeoutMs: Long = 5_000L,
    val loop: KNodeEventLoop? = null
) {
    init {
        if (port < 0 || port > 65535) {
            throw IllegalArgumentException("port must be in 0..65535, got $port")
        }
        if (maxPayloadBytes <= 0L) {
            throw IllegalArgumentException("maxPayloadBytes must be positive, got $maxPayloadBytes")
        }
        if (fragmentThresholdBytes < 0) {
            throw IllegalArgumentException("fragmentThresholdBytes must be >= 0, got $fragmentThresholdBytes")
        }
    }
}
