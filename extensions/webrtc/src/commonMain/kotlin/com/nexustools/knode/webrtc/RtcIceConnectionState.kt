package com.nexustools.knode.webrtc

/**
 * W3C `RTCIceConnectionState` values.
 */
enum class RtcIceConnectionState(val wireValue: String) {
    NEW("new"),
    CHECKING("checking"),
    CONNECTED("connected"),
    COMPLETED("completed"),
    FAILED("failed"),
    DISCONNECTED("disconnected"),
    CLOSED("closed")
}
