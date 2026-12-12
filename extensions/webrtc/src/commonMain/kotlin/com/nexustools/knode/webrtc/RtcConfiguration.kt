package com.nexustools.knode.webrtc

/**
 * W3C `RTCConfiguration` passed when creating or reconfiguring an [RtcPeerConnection].
 */
data class RtcConfiguration(
    val iceServers: List<RtcIceServer> = emptyList(),
    val iceTransportPolicy: RtcIceTransportPolicy = RtcIceTransportPolicy.ALL,
    val bundlePolicy: RtcBundlePolicy = RtcBundlePolicy.BALANCED,
    val rtcpMuxPolicy: RtcRtcpMuxPolicy = RtcRtcpMuxPolicy.REQUIRE,
    val iceCandidatePoolSize: Int = 0,
    val certificates: List<RtcCertificate> = emptyList(),
    val localBindAddress: String = "127.0.0.1"
)
