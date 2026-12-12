package com.nexustools.knode.webrtc

/**
 * W3C `RTCRtpTransceiverDirection` values.
 */
enum class RtcRtpTransceiverDirection(val wireValue: String) {
    SENDRECV("sendrecv"),
    SENDONLY("sendonly"),
    RECVONLY("recvonly"),
    INACTIVE("inactive"),
    STOPPED("stopped");

    companion object {
        fun fromWireValue(value: String): RtcRtpTransceiverDirection = when (value.trim().lowercase()) {
            "sendrecv" -> SENDRECV
            "sendonly" -> SENDONLY
            "recvonly" -> RECVONLY
            "inactive" -> INACTIVE
            "stopped" -> STOPPED
            else -> SENDRECV
        }
    }
}
