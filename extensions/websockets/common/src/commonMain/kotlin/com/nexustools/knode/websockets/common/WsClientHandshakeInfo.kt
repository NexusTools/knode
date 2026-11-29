package com.nexustools.knode.websockets.common

data class WsClientHandshakeInfo(
    val key: String,
    val expectedAccept: String,
    val requestedProtocols: List<String>,
    val requestedDeflate: WsDeflateConfig?
)
