package com.nexustools.knode.system.http

/**
 * RFC 9113 Section 7 HTTP/2 error codes.
 */
enum class KNodeHttp2ErrorCode(val code: Long) {
    NO_ERROR(0x0L),
    PROTOCOL_ERROR(0x1L),
    INTERNAL_ERROR(0x2L),
    FLOW_CONTROL_ERROR(0x3L),
    SETTINGS_TIMEOUT(0x4L),
    STREAM_CLOSED(0x5L),
    FRAME_SIZE_ERROR(0x6L),
    REFUSED_STREAM(0x7L),
    CANCEL(0x8L),
    COMPRESSION_ERROR(0x9L),
    CONNECT_ERROR(0xAL),
    ENHANCE_YOUR_CALM(0xBL),
    INADEQUATE_SECURITY(0xCL),
    HTTP_1_1_REQUIRED(0xDL);

    companion object {
        fun fromCode(code: Long): KNodeHttp2ErrorCode =
            entries.firstOrNull { it.code == code } ?: INTERNAL_ERROR
    }
}
