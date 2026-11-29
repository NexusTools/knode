package com.nexustools.knode.websockets.common

data class WsHandshakeResult(
    val acceptKey: String,
    val protocol: String?,
    val deflateConfig: WsDeflateConfig?,
    val responseHeaders: Map<String, String>
)
