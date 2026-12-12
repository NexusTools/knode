package com.nexustools.knode.webrtc

/**
 * Lightweight media track descriptor associated with [RtcRtpSender] and [RtcRtpReceiver].
 */
data class RtcMediaTrack(
    val id: String,
    val kind: String,
    val label: String = "",
    var enabled: Boolean = true,
    val muted: Boolean = false,
    val readyState: String = "live"
)
