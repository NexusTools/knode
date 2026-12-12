package com.nexustools.knode.webrtc

/**
 * W3C `RTCDataChannelState` values.
 */
enum class RtcDataChannelState(val wireValue: String) {
    CONNECTING("connecting"),
    OPEN("open"),
    CLOSING("closing"),
    CLOSED("closed")
}
