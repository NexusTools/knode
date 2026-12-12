package com.nexustools.knode.webrtc

/**
 * W3C `RTCIceGatheringState` values.
 */
enum class RtcIceGatheringState(val wireValue: String) {
    NEW("new"),
    GATHERING("gathering"),
    COMPLETE("complete")
}
