package com.nexustools.knode.webrtc

/**
 * W3C `RTCIceCandidatePair` representing the active local/remote ICE candidate pair.
 */
data class RtcIceCandidatePair(
    val local: RtcIceCandidate,
    val remote: RtcIceCandidate
)
