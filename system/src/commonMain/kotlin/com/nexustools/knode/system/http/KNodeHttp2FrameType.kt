package com.nexustools.knode.system.http

/**
 * RFC 9113 HTTP/2 frame type identifiers.
 */
enum class KNodeHttp2FrameType(val code: Int) {
    DATA(0x0),
    HEADERS(0x1),
    PRIORITY(0x2),
    RST_STREAM(0x3),
    SETTINGS(0x4),
    PUSH_PROMISE(0x5),
    PING(0x6),
    GOAWAY(0x7),
    WINDOW_UPDATE(0x8),
    CONTINUATION(0x9),
    UNKNOWN(-1);

    companion object {
        fun fromCode(code: Int): KNodeHttp2FrameType =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}
