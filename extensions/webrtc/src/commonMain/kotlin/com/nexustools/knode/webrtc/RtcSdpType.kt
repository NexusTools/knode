package com.nexustools.knode.webrtc

/**
 * W3C `RTCSdpType` values for SDP offer/answer negotiation.
 */
enum class RtcSdpType(val wireValue: String) {
    OFFER("offer"),
    PRANSWER("pranswer"),
    ANSWER("answer"),
    ROLLBACK("rollback");

    companion object {
        fun fromWireValue(value: String): RtcSdpType = when (value.trim().lowercase()) {
            "offer" -> OFFER
            "pranswer" -> PRANSWER
            "answer" -> ANSWER
            "rollback" -> ROLLBACK
            else -> throw IllegalArgumentException("Unknown RTCSdpType '$value'")
        }
    }
}
