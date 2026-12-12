package com.nexustools.knode.webrtc

/**
 * W3C `RTCSignalingState` values.
 */
enum class RtcSignalingState(val wireValue: String) {
    STABLE("stable"),
    HAVE_LOCAL_OFFER("have-local-offer"),
    HAVE_REMOTE_OFFER("have-remote-offer"),
    HAVE_LOCAL_PRANSWER("have-local-pranswer"),
    HAVE_REMOTE_PRANSWER("have-remote-pranswer"),
    CLOSED("closed")
}
