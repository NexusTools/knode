package com.nexustools.knode.system.http

/**
 * RFC 9113 HTTP/2 frame header flag bitmasks.
 */
object KNodeHttp2FrameFlags {
    const val NONE: Int = 0x0
    const val END_STREAM: Int = 0x1
    const val ACK: Int = 0x1
    const val END_HEADERS: Int = 0x4
    const val PADDED: Int = 0x8
    const val PRIORITY: Int = 0x20
}
