package com.nexustools.knode.websockets.server

import com.nexustools.knode.api.KNodeNetSocket
import com.nexustools.knode.io.KNodeDisposable

/**
 * HTTP/HTTPS server capability contract enabling seamless `Upgrade` interception and
 * attachment by [WebSocketServer] alongside regular HTTP request handling.
 */
interface WsUpgradeEmitter {
    fun onUpgrade(
        listener: (request: WebSocketUpgradeRequest, socket: KNodeNetSocket, head: ByteArray) -> Unit
    ): KNodeDisposable
}
