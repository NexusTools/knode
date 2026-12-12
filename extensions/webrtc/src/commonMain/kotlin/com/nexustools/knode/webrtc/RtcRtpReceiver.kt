package com.nexustools.knode.webrtc

/**
 * W3C `RTCRtpReceiver` representing an inbound media track.
 */
class RtcRtpReceiver(
    val id: String,
    val track: RtcMediaTrack,
    val transport: RtcIceTransport? = null
)
