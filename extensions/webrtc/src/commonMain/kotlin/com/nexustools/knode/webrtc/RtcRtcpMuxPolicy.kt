package com.nexustools.knode.webrtc

/**
 * W3C `RTCRtcpMuxPolicy` controlling RTCP multiplexing negotiation.
 */
enum class RtcRtcpMuxPolicy(val wireValue: String) {
    NEGOTIATE("negotiate"),
    REQUIRE("require");

    companion object {
        fun fromWireValue(value: String): RtcRtcpMuxPolicy = when (value.trim().lowercase()) {
            "negotiate" -> NEGOTIATE
            else -> REQUIRE
        }
    }
}
