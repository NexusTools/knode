package com.nexustools.knode.webrtc

/**
 * W3C `RTCRtpSender` controlling an outbound media track.
 */
class RtcRtpSender(
    val id: String,
    var track: RtcMediaTrack?,
    val streams: List<String> = emptyList(),
    val transport: RtcIceTransport? = null
) {
    fun replaceTrack(newTrack: RtcMediaTrack?) {
        track = newTrack
    }
}
