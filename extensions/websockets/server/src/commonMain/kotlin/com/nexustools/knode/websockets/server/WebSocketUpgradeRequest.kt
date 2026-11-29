package com.nexustools.knode.websockets.server

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.modules.url.URL

/**
 * Metadata for an incoming HTTP/1.1 WebSocket upgrade request passed to `handleUpgrade`
 * or HTTP upgrade verification callbacks.
 */
data class WebSocketUpgradeRequest(
    val method: String,
    val url: String,
    val httpVersion: String,
    val headers: Map<String, String>,
    val rawHeaders: List<String>,
    val socket: KNodeNetSocket
) {
    val parsedUrl: URL by lazy {
        val host = headers["host"] ?: "localhost"
        URL(url, "http://$host")
    }

    val pathname: String
        get() = parsedUrl.pathname

    val remoteAddress: String?
        get() = socket.remoteAddress

    val remotePort: Int?
        get() = socket.remotePort
}
