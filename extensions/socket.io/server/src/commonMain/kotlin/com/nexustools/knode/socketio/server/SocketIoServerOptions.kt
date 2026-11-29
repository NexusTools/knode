package com.nexustools.knode.socketio.server

import com.nexustools.knode.api.KNodeHttpServer
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsOptions
import com.nexustools.knode.websockets.common.WsDeflateConfig

/**
 * Configuration options for [SocketIoServer] and its embedded [EngineIoServer].
 */
data class SocketIoServerOptions(
    val host: String = "127.0.0.1",
    val port: Int = 0,
    val path: String = "/socket.io/",
    val pingIntervalMs: Long = 25_000L,
    val pingTimeoutMs: Long = 20_000L,
    val maxHttpBufferSize: Long = 1_000_000L,
    val transports: List<String> = listOf("polling", "websocket"),
    val allowUpgrades: Boolean = true,
    val connectTimeoutMs: Long = 45_000L,
    val corsAllowOrigin: String? = null,
    val perMessageDeflate: WsDeflateConfig = WsDeflateConfig(),
    val tlsOptions: KNodeTlsOptions? = null,
    val httpServer: KNodeHttpServer? = null,
    val loop: KNodeEventLoop? = null
) {
    init {
        if (port < 0 || port > 65535) {
            throw IllegalArgumentException("port must be in 0..65535, got $port")
        }
        if (pingIntervalMs <= 0L) {
            throw IllegalArgumentException("pingIntervalMs must be positive, got $pingIntervalMs")
        }
        if (pingTimeoutMs <= 0L) {
            throw IllegalArgumentException("pingTimeoutMs must be positive, got $pingTimeoutMs")
        }
        if (maxHttpBufferSize <= 0L) {
            throw IllegalArgumentException("maxHttpBufferSize must be positive, got $maxHttpBufferSize")
        }
    }
}
