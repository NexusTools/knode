package com.nexustools.knode.webrtc

/**
 * W3C `RTCPeerConnectionState` values.
 */
enum class RtcPeerConnectionState(val wireValue: String) {
    NEW("new"),
    CONNECTING("connecting"),
    CONNECTED("connected"),
    DISCONNECTED("disconnected"),
    FAILED("failed"),
    CLOSED("closed")
}
