package com.nexustools.knode.model

/**
 * Standard HTTP/2 pseudo-headers and error codes matching `http2.constants`.
 */
object KNodeHttp2Constants {
    const val HTTP2_HEADER_STATUS: String = ":status"
    const val HTTP2_HEADER_METHOD: String = ":method"
    const val HTTP2_HEADER_AUTHORITY: String = ":authority"
    const val HTTP2_HEADER_SCHEME: String = ":scheme"
    const val HTTP2_HEADER_PATH: String = ":path"

    const val NGHTTP2_NO_ERROR: Int = 0
    const val NGHTTP2_PROTOCOL_ERROR: Int = 1
    const val NGHTTP2_INTERNAL_ERROR: Int = 2
    const val NGHTTP2_FLOW_CONTROL_ERROR: Int = 3
    const val NGHTTP2_SETTINGS_TIMEOUT: Int = 4
    const val NGHTTP2_STREAM_CLOSED: Int = 5
    const val NGHTTP2_FRAME_SIZE_ERROR: Int = 6
    const val NGHTTP2_REFUSED_STREAM: Int = 7
    const val NGHTTP2_CANCEL: Int = 8
    const val NGHTTP2_COMPRESSION_ERROR: Int = 9
    const val NGHTTP2_CONNECT_ERROR: Int = 10
    const val NGHTTP2_ENHANCE_YOUR_CALM: Int = 11
    const val NGHTTP2_INADEQUATE_SECURITY: Int = 12
    const val NGHTTP2_HTTP_1_1_REQUIRED: Int = 13
}
