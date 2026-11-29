package com.nexustools.knode.model

/**
 * HTTP/2 SETTINGS frame parameters.
 */
data class KNodeHttp2Settings(
    val headerTableSize: Int = 4096,
    val enablePush: Boolean = true,
    val initialWindowSize: Int = 65535,
    val maxFrameSize: Int = 16384,
    val maxConcurrentStreams: Int = 100,
    val maxHeaderListSize: Int = 65535,
    val enableConnectProtocol: Boolean = false
)
