package com.nexustools.knode.socketio.client

import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeTlsConnectOptions

/**
 * Configuration options for [SocketIoClient], [SocketIoManager], and [SocketIoClientSocket],
 * compatible with Socket.IO v4 and GenericUI `SocketIoOptions`.
 */
data class SocketIoClientOptions(
    val path: String = "/socket.io/",
    val namespace: String = "/",
    val query: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
    val extraHeaders: Map<String, String> = emptyMap(),
    val auth: Map<String, Any?> = emptyMap(),
    val reconnection: Boolean = true,
    val reconnectionAttempts: Int = Int.MAX_VALUE,
    val reconnectionDelayMs: Long = 1_000L,
    val reconnectionDelayMaxMs: Long = 5_000L,
    val randomizationFactor: Double = 0.5,
    val timeoutMs: Long = 20_000L,
    val ackTimeoutMs: Long = 0L,
    val transports: List<String> = listOf("polling", "websocket"),
    val upgrade: Boolean = true,
    val autoConnect: Boolean = true,
    val forceNew: Boolean = false,
    val multiplex: Boolean = true,
    val tlsOptions: KNodeTlsConnectOptions? = null,
    val loop: KNodeEventLoop? = null
) {
    init {
        if (reconnectionDelayMs < 0L) {
            throw IllegalArgumentException("reconnectionDelayMs must be >= 0, got $reconnectionDelayMs")
        }
        if (reconnectionDelayMaxMs < reconnectionDelayMs) {
            throw IllegalArgumentException("reconnectionDelayMaxMs must be >= reconnectionDelayMs")
        }
        if (randomizationFactor < 0.0 || randomizationFactor > 1.0) {
            throw IllegalArgumentException("randomizationFactor must be in 0.0..1.0, got $randomizationFactor")
        }
        if (timeoutMs < 0L) {
            throw IllegalArgumentException("timeoutMs must be >= 0, got $timeoutMs")
        }
    }

    fun mergedHeaders(): Map<String, String> {
        if (headers.isEmpty()) return extraHeaders
        if (extraHeaders.isEmpty()) return headers
        return LinkedHashMap<String, String>(headers.size + extraHeaders.size).apply {
            putAll(headers)
            putAll(extraHeaders)
        }
    }
}
