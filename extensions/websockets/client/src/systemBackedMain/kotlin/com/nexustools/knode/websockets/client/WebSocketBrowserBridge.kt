package com.nexustools.knode.websockets.client

import com.nexustools.knode.websockets.common.WsException

internal actual object WebSocketBrowserBridge {
    actual fun shouldUseBrowserWebSocket(): Boolean = false

    actual fun openBrowserWebSocket(
        url: String,
        protocols: List<String>,
        onOpen: (protocol: String?, extensions: String?) -> Unit,
        onText: (String) -> Unit,
        onBinary: (ByteArray) -> Unit,
        onClose: (code: Int, reason: String, wasClean: Boolean) -> Unit,
        onError: (Throwable) -> Unit
    ): WsBrowserSocketHandle {
        throw WsException(
            message = "Browser WebSocket transport is only available in JS/WasmJs browser environments",
            code = "ERR_WS_UNSUPPORTED_PLATFORM"
        )
    }
}
