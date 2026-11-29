package com.nexustools.knode.socketio.server

/**
 * Connection handshake details exposed on [SocketIoServerSocket.handshake] for authentication,
 * HTTP header inspection, and query parsing inside [SocketIoMiddleware].
 */
data class SocketIoHandshake(
    val headers: Map<String, String> = emptyMap(),
    val query: Map<String, String> = emptyMap(),
    val auth: Map<String, Any?> = emptyMap(),
    val url: String = "",
    val address: String? = null,
    val secure: Boolean = false
)
