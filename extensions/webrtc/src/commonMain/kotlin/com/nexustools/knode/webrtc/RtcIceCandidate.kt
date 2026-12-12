package com.nexustools.knode.webrtc

/**
 * W3C `RTCIceCandidate` carrying a serialized SDP `a=candidate:...` attribute and parsed fields.
 */
data class RtcIceCandidate(
    val candidate: String,
    val sdpMid: String? = "0",
    val sdpMLineIndex: Int? = 0,
    val usernameFragment: String? = null,
    val foundation: String? = null,
    val component: Int = 1,
    val protocol: String = "udp",
    val priority: Long = 0L,
    val address: String? = null,
    val port: Int? = null,
    val type: String? = null,
    val relatedAddress: String? = null,
    val relatedPort: Int? = null
)
