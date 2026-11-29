package com.nexustools.knode.system.http

/**
 * RFC 9113 HTTP/2 connection settings parameters.
 */
data class KNodeHttp2Settings(
    val headerTableSize: Int = 4096,
    val enablePush: Boolean = true,
    val maxConcurrentStreams: Long = 0xFFFF_FFFFL,
    val initialWindowSize: Int = 65535,
    val maxFrameSize: Int = 16384,
    val maxHeaderListSize: Long = 0xFFFF_FFFFL
) {
    companion object {
        const val ID_HEADER_TABLE_SIZE: Int = 0x1
        const val ID_ENABLE_PUSH: Int = 0x2
        const val ID_MAX_CONCURRENT_STREAMS: Int = 0x3
        const val ID_INITIAL_WINDOW_SIZE: Int = 0x4
        const val ID_MAX_FRAME_SIZE: Int = 0x5
        const val ID_MAX_HEADER_LIST_SIZE: Int = 0x6
    }
}
