package com.nexustools.knode.webrtc

/**
 * W3C `RTCRtpTransceiver` pairing an [RtcRtpSender] and [RtcRtpReceiver] on a negotiated media `mid`.
 */
class RtcRtpTransceiver(
    val mid: String?,
    val kind: String,
    val sender: RtcRtpSender,
    val receiver: RtcRtpReceiver,
    var direction: RtcRtpTransceiverDirection = RtcRtpTransceiverDirection.SENDRECV,
    var currentDirection: RtcRtpTransceiverDirection? = null,
    var stopped: Boolean = false
) {
    fun stop() {
        stopped = true
        direction = RtcRtpTransceiverDirection.STOPPED
        currentDirection = RtcRtpTransceiverDirection.STOPPED
    }
}
