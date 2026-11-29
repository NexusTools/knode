package com.nexustools.knode.websockets.client

internal interface WebSocketTransportCallbacks {
    fun onOpen(protocol: String?, statusCode: Int, responseHeaders: Map<String, String>)
    fun onText(text: String)
    fun onBinary(bytes: ByteArray)
    fun onPing(payload: ByteArray)
    fun onPong(payload: ByteArray)
    fun onClose(code: Int, reason: String, wasClean: Boolean)
    fun onError(error: Throwable)
    fun onDrain()
}
