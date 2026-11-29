package com.nexustools.knode.websockets.client

internal interface WsBrowserSocketHandle {
    val protocol: String?
    val extensions: String?
    val bufferedAmount: Long

    fun sendText(text: String)
    fun sendBinary(bytes: ByteArray)
    fun close(code: Int, reason: String)
    fun terminate()
}

internal expect object WebSocketBrowserBridge {
    fun shouldUseBrowserWebSocket(): Boolean

    fun openBrowserWebSocket(
        url: String,
        protocols: List<String>,
        onOpen: (protocol: String?, extensions: String?) -> Unit,
        onText: (String) -> Unit,
        onBinary: (ByteArray) -> Unit,
        onClose: (code: Int, reason: String, wasClean: Boolean) -> Unit,
        onError: (Throwable) -> Unit
    ): WsBrowserSocketHandle
}
