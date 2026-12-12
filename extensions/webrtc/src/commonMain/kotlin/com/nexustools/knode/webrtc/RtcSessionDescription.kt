package com.nexustools.knode.webrtc

/**
 * W3C `RTCSessionDescription` encapsulating an SDP offer, answer, pranswer, or rollback.
 */
data class RtcSessionDescription(
    val type: RtcSdpType,
    val sdp: String
)
