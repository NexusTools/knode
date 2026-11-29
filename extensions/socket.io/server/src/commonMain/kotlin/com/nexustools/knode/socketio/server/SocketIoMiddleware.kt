package com.nexustools.knode.socketio.server

/**
 * Namespace-level connection middleware invoked before admitting a [SocketIoServerSocket].
 * Invoke `next(null)` to allow the connection or `next(Throwable)` to reject it with `CONNECT_ERROR`.
 */
fun interface SocketIoMiddleware {
    fun intercept(socket: SocketIoServerSocket, next: (Throwable?) -> Unit)
}
